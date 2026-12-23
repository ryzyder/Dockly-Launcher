package com.dockly.launcher;

import java.io.IOException;
import java.net.URI;
import java.util.*;

final class DocklyList {
    static final class Source {
        final String name, group, url, logo;
        Source(String n,String g,String u,String l) { name=n; group=g; url=u; logo=l; }
    }
    String name="Dockly List";
    final List<Source> indexes=new ArrayList<>(), playlists=new ArrayList<>(),
            channels=new ArrayList<>(), videos=new ArrayList<>();

    static String link(String text) {
        URI u=URI.create(text);
        if (u.getHost()==null || u.getUserInfo()!=null ||
            !("https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme())))
            throw new IllegalArgumentException();
        return text;
    }
    static String remote(String text) {
        String s=text.trim();
        if(s.matches("[A-Za-z0-9]{6,16}"))return "https://pastebin.com/raw/"+s;
        if(s.matches("(?i)(?:https?://)?(?:www\\.)?pastebin\\.com/(?:raw/)?[a-z0-9]+/?")){
            s=s.replaceFirst("/$","");
            return "https://pastebin.com/raw/"+s.substring(s.lastIndexOf('/')+1);
        }
        return s.startsWith("https://")&&!s.contains("\n")&&!s.contains("|")?link(s):"";
    }
    static boolean xml(String url){return URI.create(url).getPath().toLowerCase(Locale.ROOT).endsWith(".xml");}
    static Games.Sys system(String token,String url) {
        if(token.isEmpty())return Games.classify("x.zip",Collections.singletonList(URI.create(url).getPath()));
        String key=Games.norm(token);
        for(Games.Sys s:Games.SYSTEMS){
            if(Games.norm(s.id).equals(key)||Games.norm(s.name).equals(key))return s;
            for(String alias:s.keys)if(Games.norm(alias).equals(key))return s;
        }
        return null;
    }
    static DocklyList parse(String input)throws IOException {
        DocklyList list=new DocklyList();
        String section="";
        int row=0,count=0;
        for(String line:input.replaceFirst("^\\uFEFF","").split("\\r?\\n")){
            row++;
            String s=line.trim();
            if(s.isEmpty()||s.startsWith("#")||s.startsWith(";"))continue;
            try {
                if(s.startsWith("[")&&s.endsWith("]")){
                    section=s.substring(1,s.length()-1).trim().toUpperCase(Locale.ROOT);
                    if(!section.matches("DOCKLY|ROMS|IPTV|CHANNELS|VIDEOS"))throw new IllegalArgumentException();
                    continue;
                }
                if(section.equals("DOCKLY")){
                    String[] p=s.split("=",2);
                    if(p.length!=2)throw new IllegalArgumentException();
                    if(p[0].trim().equalsIgnoreCase("name"))list.name=p[1].trim();
                    else if(!p[0].trim().equalsIgnoreCase("version")||!p[1].trim().equals("1"))throw new IllegalArgumentException();
                    continue;
                }
                String[] p=s.split("\\|",-1);
                for(int i=0;i<p.length;i++)p[i]=p[i].trim();
                if(s.length()>8192||++count>10000)throw new IllegalArgumentException();
                if(section.equals("ROMS")||section.isEmpty()){
                    String url=link(p[p.length-1]);
                    Games.Sys sys=system(p.length==2?p[0]:"",url);
                    if(p.length>2||sys==null||!url.startsWith("https://")||!xml(url)||list.indexes.size()>=16)
                        throw new IllegalArgumentException();
                    list.indexes.add(new Source(sys.id,"",url,""));
                }else if(section.equals("IPTV")){
                    if(p.length>2||list.playlists.size()>=32)throw new IllegalArgumentException();
                    list.playlists.add(new Source(p.length==2?p[0]:list.name,"",link(p[p.length-1]),""));
                }else{
                    if(p.length<2||p.length>4||p[0].isEmpty())throw new IllegalArgumentException();
                    Source e=new Source(p[0],p.length>2&&!p[1].isEmpty()?p[1]:list.name,link(p.length>2?p[2]:p[1]),
                            p.length==4&&!p[3].isEmpty()?link(p[3]):"");
                    (section.equals("CHANNELS")?list.channels:list.videos).add(e);
                }
            }catch(IllegalArgumentException e){throw new IOException("Dockly List · #"+row);}
        }
        if(count==0)throw new IOException("Dockly List · 0");
        return list;
    }
}
