package com.dockly.launcher;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** Catálogos de archivos originales. Se conserva solo el mejor candidato de cada título. */
final class ArchiveIndex {
    static final Pattern SUFFIX = Pattern.compile("(?i)^(.+?)_(Europe|USA|World)(?:_(?:Aftermarket|Unl|Rev[0-9]+))*\\.([a-z0-9]+)$");
    static final Pattern TAG = Pattern.compile("\\(([^()]*)\\)|\\[([^\\[\\]]*)\\]");
    static final Pattern REV = Pattern.compile("(?:rev(?:ision)?\\.?\\s*|v)([0-9]+|[a-z])(?:\\.([0-9]+))?");
    static final Pattern LANG = Pattern.compile("(?:[a-z]{2}(?:-[a-z]{2})?)(?:\\s*,\\s*[a-z]{2}(?:-[a-z]{2})?)*");
    static final Pattern DISC = Pattern.compile("(?:disc|disk|side|part|tape|cd)\\s*[a-z0-9]+.*");
    static final Pattern BAD = Pattern.compile(".*\\b(beta|alpha|proto|prototype|demo|sample|preview|kiosk|program|pirate|bios|hack|test version|test drive version)\\b.*");
    static final Pattern BAD_DUMP = Pattern.compile("(?:b|h|o|t|p|f|tr)\\d*");
    private static final Pattern CONTROL=Pattern.compile(".*\\p{Cntrl}.*");
    private static final Pattern ALTERNATE=Pattern.compile(".*\\b(alt|alternate|reprint|virtual console|sega channel|seganet|genesis mini|steam version)\\b.*");
    private static final Pattern EUROPE=Pattern.compile("e|eu|eur|europe|european|ue|europa|jue|jeu|spain|portugal|uk|united kingdom|england|france|germany|italy|netherlands|sweden");
    private static final Pattern LOCAL=Pattern.compile("spain|portugal|england|uk|united kingdom");
    private static final Pattern FOREIGN=Pattern.compile("france|germany|italy|netherlands|sweden");
    private static final Pattern USA=Pattern.compile("u|us|usa|ju|uj|united states");
    private static final Pattern WORLD=Pattern.compile("w|world|worldwide");
    private static final Pattern ACCEPTED=Pattern.compile("english|spanish|portuguese|español|português");
    private static final Pattern OTHER=Pattern.compile("japanese|german|french|italian|chinese|simple chinese|korean|russian");
    private static final Pattern HIDDEN=Pattern.compile("(?i)true|1");
    private static final Pattern HASH=Pattern.compile("(?i)[a-f0-9]{64}");
    static final class Entry {
        final String system, file, title, url, key;
        final int region, language, revision, standard;
        final long size;
        final String sha;
        Entry(String sys, String f, String t, String u, int r, int l, int rev, int std, long bytes, String hash) {
            this(sys,f,t,u,r,l,rev,std,bytes,hash,titleKey(sys,t));
        }
        Entry(String sys,String f,String t,String u,int r,int l,int rev,int std,long bytes,String hash,String normalized) {
            system=sys; file=f; title=t; url=u; region=r; language=l; revision=rev; standard=std; size=bytes; sha=hash;
            key=normalized;
        }
        boolean better(Entry o) {
            if (region!=o.region) return region<o.region;
            if (language!=o.language) return language>o.language;
            if (standard!=o.standard) return standard>o.standard;
            if (revision!=o.revision) return revision>o.revision;
            return file.compareToIgnoreCase(o.file)<0;
        }
    }
    final Map<String,Entry> selected=new LinkedHashMap<>();
    final String preferred;
    int files, candidates, zipCount, excluded, duplicates;
    ArchiveIndex(Locale locale) { preferred=locale.getLanguage().toLowerCase(Locale.ROOT); }

    static final Pattern MARKS=Pattern.compile("\\p{M}+"), PUNCT=Pattern.compile("[^\\p{L}\\p{N}]+"), SPACES=Pattern.compile("\\s+"), COMMA=Pattern.compile("\\s*,\\s*");
    static String titleKey(String sys,String title) {
        String clean=MARKS.matcher(Normalizer.normalize(title,Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
        return sys+"|"+PUNCT.matcher(clean).replaceAll(" ").trim();
    }
    static String display(String name) {
        Matcher suffix=SUFFIX.matcher(name);
        if(suffix.matches())name=suffix.group(1)+"."+suffix.group(3);
        int dot=name.lastIndexOf('.');
        String raw=(dot>0?name.substring(0,dot):name).replace('_',' ');
        Matcher tags=TAG.matcher(raw);
        StringBuffer shown=new StringBuffer();
        while(tags.find()) {
            String val=tags.group(1)!=null?tags.group(1):tags.group(2);
            if(!DISC.matcher(val.toLowerCase(Locale.ROOT)).matches())tags.appendReplacement(shown," ");
        }
        tags.appendTail(shown);
        return SPACES.matcher(shown).replaceAll(" ").trim();
    }
    static boolean fits(Games.Sys sys,String path){
        int at=path.lastIndexOf('.');
        if(at<=0)return false;
        String ext=path.substring(at+1).toLowerCase(Locale.ROOT);
        return ext.equals("zip")||ext.equals("7z")||Games.has(sys.exts,ext)||Games.has(sys.amb,ext);
    }
    private Entry analyze(Games.Sys sys,String path,URI base,long size,String sha) throws IOException {
        if(path==null||path.indexOf('\\')>=0||path.contains("|")||path.startsWith("/")||CONTROL.matcher(path).matches())return null;
        String[] segments=path.split("/",-1);
        for(String s:segments)if(s.isEmpty()||s.equals("..")||s.equals("."))return null;
        String file=segments[segments.length-1];
        if(file.startsWith(".")||!fits(sys,file)||file.getBytes(StandardCharsets.UTF_8).length>235)return null;
        candidates++; if(file.toLowerCase(Locale.ROOT).endsWith(".zip"))zipCount++;
        int region=9,lang=0,rev=0,std=1;
        Matcher suffix=SUFFIX.matcher(file);
        if(suffix.matches())region=suffix.group(2).equalsIgnoreCase("Europe")?0:suffix.group(2).equalsIgnoreCase("USA")?1:2;
        Matcher tags=TAG.matcher(file);
        while(tags.find()){
            boolean square=tags.group(2)!=null;
            String val=tags.group(square?2:1).trim().toLowerCase(Locale.ROOT);
            if(BAD.matcher(val).matches()||(square&&BAD_DUMP.matcher(val).matches()))return null;
            if(ALTERNATE.matcher(val).matches())std=0;
            Matcher v=REV.matcher(val);
            if(v.matches()){
                String n=v.group(1);
                if(n.length()<6)rev=(Character.isLetter(n.charAt(0))?n.charAt(0)-96:Integer.parseInt(n))*1000;
                if(v.group(2)!=null&&v.group(2).length()<=3)rev+=Integer.parseInt(v.group(2));
                continue;
            }
            boolean territory=false;
            for(String token:COMMA.split(val)){
                if(EUROPE.matcher(token).matches()){
                    territory=true;region=0;
                    if(LOCAL.matcher(token).matches())
                        lang=Math.max(lang,score(token.equals("spain")?"es":token.equals("portugal")?"pt":"en"));
                    if(FOREIGN.matcher(token).matches()&&lang==0)lang=-1;
                }else if(USA.matcher(token).matches()){
                    territory=true;region=Math.min(region,1);
                }else if(WORLD.matcher(token).matches()){territory=true;region=Math.min(region,2);}
            }
            if(territory)continue;
            if(ACCEPTED.matcher(val).matches())val=val.startsWith("en")?"en":val.startsWith("p")?"pt":"es";
            if(OTHER.matcher(val).matches())val="xx";
            if(LANG.matcher(val).matches()){
                int best=-1;
                for(String code:COMMA.split(val))best=Math.max(best,score(code.substring(0,2)));
                lang=lang==0?best:Math.max(lang,best);
            }
        }
        String title=display(file);
        if(region>2||lang<0||title.isEmpty())return null;
        StringBuilder url=new StringBuilder(base.toASCIIString());
        for(int i=0;i<segments.length;i++){
            if(i>0)url.append('/');
            url.append(URLEncoder.encode(segments[i],"UTF-8").replace("+","%20"));
        }
        return new Entry(sys.id,file,title,url.toString(),region,lang,rev,std,size,sha);
    }
    int score(String code){
        if(!code.equals("es")&&!code.equals("en")&&!code.equals("pt"))return -1;
        return code.equals(preferred)?3:1;
    }
    void read(Games.Sys system,String source,InputStream data) throws Exception {
        URI base=URI.create(source).resolve(".");
        if(!"https".equalsIgnoreCase(base.getScheme())||base.getHost()==null||base.getUserInfo()!=null)throw new IOException("HTTPS");
        SAXParserFactory factory=SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        XMLReader parser=factory.newSAXParser().getXMLReader();
        parser.setFeature("http://xml.org/sax/features/external-general-entities",false);
        parser.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        parser.setEntityResolver((pub,id)->{throw new SAXException("XML");});
        // Android y JDK no admiten exactamente las mismas opciones de SAX. Rechazar DTD antes de analizar.
        BufferedInputStream in=new BufferedInputStream(data);
        in.mark(8192);
        byte[] prefix=new byte[8192];int len=0,n;
        while(len<prefix.length&&(n=in.read(prefix,len,prefix.length-len))>0)len+=n;
        in.reset();
        String head=new String(prefix,0,len,StandardCharsets.UTF_8).replaceFirst("^\\uFEFF","").trim();
        if(!head.matches("(?s)(?:<\\?xml[^>]*>\\s*)?<files(?:\\s[^>]*)?>.*"))throw new IOException("XML <files>");
        parser.setContentHandler(new DefaultHandler(){
            int depth; boolean original,hidden;
            String path,field,sha; long bytes;
            final StringBuilder text=new StringBuilder();
            @Override public void startElement(String uri,String name,String q,Attributes a)throws SAXException{
                if(++depth>12)throw new SAXException("XML");
                if(depth==1&&!name.equals("files"))throw new SAXException("XML");
                if(depth==2&&name.equals("file")){
                    if(++files>50000)throw new SAXException("50000");
                    path=a.getValue("name");original="original".equalsIgnoreCase(a.getValue("source"));
                    hidden="true".equalsIgnoreCase(a.getValue("private"));bytes=-1;sha="";
                }
                if(depth==3){field=name;text.setLength(0);}
            }
            @Override public void characters(char[] c,int off,int count){if(depth==3&&text.length()<128)text.append(c,off,Math.min(count,128));}
            @Override public void endElement(String uri,String name,String q)throws SAXException{
                if(depth==3){
                    if("private".equals(field))hidden|=HIDDEN.matcher(text.toString().trim()).matches();
                    if("size".equals(field))try{bytes=Long.parseLong(text.toString().trim());}catch(NumberFormatException ignored){}
                    if("sha256".equals(field)&&HASH.matcher(text.toString().trim()).matches())sha=text.toString().trim();
                }
                if(depth==2&&name.equals("file")&&original&&!hidden&&bytes!=0){
                    try{
                        int prev=candidates;
                        Entry e=analyze(system,path,base,bytes,sha);
                        if(e!=null){
                            Entry old=selected.get(e.key);
                            if(old!=null)duplicates++;
                            if(old==null||e.better(old))selected.put(e.key,e);
                        }else if(prev!=candidates)excluded++;
                    }catch(IOException ex){throw new SAXException(ex);}
                }
                depth--;
            }
        });
        parser.parse(new InputSource(new InputStreamReader(in,StandardCharsets.UTF_8)));
    }
}
