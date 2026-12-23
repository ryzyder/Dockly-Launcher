package com.dockly.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** A manual refresh switches the active snapshot only after all indexes parse successfully. */
final class ListSource {
    static SharedPreferences prefs(Context c){ return c.getSharedPreferences("launcher",Context.MODE_PRIVATE); }
    static File dir(Context c,int slot){ return new File(c.getNoBackupFilesDir(),"dockly-list-"+slot); }
    static int slot(Context c){return prefs(c).getInt("listSlot",-1);}
    static void copy(InputStream in,OutputStream out,int max)throws IOException{
        if(in==null)throw new IOException("Dockly List");
        byte[] buf=new byte[16384];
        for(int n;(n=in.read(buf))!=-1;){
            if((max-=n)<0)throw new IOException(Tr.t("lista demasiado grande"));
            out.write(buf,0,n);
        }
    }
    static void fetch(String url,OutputStream out,int max)throws IOException{
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(25000); c.setUseCaches(false);
        try {
            if(c.getResponseCode()!=200||!"https".equals(c.getURL().getProtocol()))throw new IOException("HTTP "+c.getResponseCode());
            try(InputStream in=c.getInputStream()){copy(in,out,max);}
        }finally{c.disconnect();}
    }
    static String read(InputStream in)throws IOException{
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        copy(in,data,1024*1024);
        return data.toString("UTF-8");
    }
    static DocklyList current(Context c)throws IOException{
        if(slot(c)<0)return new DocklyList();
        try(InputStream in=new FileInputStream(new File(dir(c,slot(c)),"list.dkl"))){return DocklyList.parse(read(in));}
    }
    static ArchiveIndex index(File dir,DocklyList list)throws Exception{
        ArchiveIndex all=new ArchiveIndex(Locale.getDefault());
        int i=0;
        for(DocklyList.Source src:list.indexes){
            try(InputStream in=new FileInputStream(new File(dir,(i++)+".xml"))){all.read(Games.sys(src.name),src.url,in);}
        }
        return all;
    }
    // Disposable, app-private cache. Keep the XML to rebuild for another system language.
    static ArchiveIndex cached(File dir,DocklyList list)throws Exception {
        File data=new File(dir,"selected-v2.bin");
        String language=Locale.getDefault().getLanguage();
        if(data.isFile())try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(data)))){
            if(language.equals(in.readUTF())){
                int n=in.readInt();
                if(n<0||n>50000)throw new IOException();
                ArchiveIndex result=new ArchiveIndex(Locale.getDefault());
                for(int i=0;i<n;i++){
                    ArchiveIndex.Entry e=new ArchiveIndex.Entry(in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF(),
                        in.readInt(),in.readInt(),in.readInt(),in.readInt(),in.readLong(),in.readUTF(),in.readUTF());
                    result.selected.put(e.key,e);
                }
                return result;
            }
        }catch(IOException ignored){data.delete();}
        ArchiveIndex result=index(dir,list);
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(data)))){
            out.writeUTF(language);out.writeInt(result.selected.size());
            for(ArchiveIndex.Entry e:result.selected.values()){
                out.writeUTF(e.system);out.writeUTF(e.file);out.writeUTF(e.title);out.writeUTF(e.url);
                out.writeInt(e.region);out.writeInt(e.language);out.writeInt(e.revision);out.writeInt(e.standard);
                out.writeLong(e.size);out.writeUTF(e.sha);out.writeUTF(e.key);
            }
        }catch(IOException ignored){data.delete();}
        return result;
    }
    static synchronized ArchiveIndex games(Context c)throws Exception{return cached(dir(c,slot(c)),current(c));}
    static void clear(File dir){
        File[] files=dir.listFiles();
        if(files!=null)for(File f:files)if(f.isFile())f.delete();
        dir.delete();
    }
    static synchronized void remove(Context c){
        prefs(c).edit().remove("listSlot").remove("listRemote").remove("listName").remove("listRoms").commit();
        clear(dir(c,0));clear(dir(c,1));
    }
    static synchronized String save(Context c,String input,Uri file)throws Exception{
        if(file!=null)try(InputStream in=c.getContentResolver().openInputStream(file)){input=read(in);}
        if(input==null) {
            input=prefs(c).getString("listRemote","");
            if(input.isEmpty())try(InputStream in=new FileInputStream(new File(dir(c,slot(c)),"list.dkl"))){input=read(in);}
        }
        input=input.trim();
        String url=DocklyList.remote(input);
        if(!url.isEmpty()&&!DocklyList.xml(url)){
            ByteArrayOutputStream data=new ByteArrayOutputStream();
            fetch(url,data,1024*1024);
            input=data.toString("UTF-8");
        }
        DocklyList list=DocklyList.parse(input);
        int next=slot(c)==0?1:0;
        File dir=dir(c,next); clear(dir);
        if(!dir.mkdirs())throw new IOException("Dockly List");
        try{
            try(FileOutputStream out=new FileOutputStream(new File(dir,"list.dkl"))){out.write(input.getBytes(StandardCharsets.UTF_8));}
            int i=0;
            for(DocklyList.Source src:list.indexes){
                try(FileOutputStream out=new FileOutputStream(new File(dir,(i++)+".xml"))){fetch(src.url,out,8*1024*1024);}
            }
            int size=cached(dir,list).selected.size();
            String name=list.name+" · "+size+" ROM · "+list.playlists.size()+" IPTV · "+list.channels.size()+" TV · "+list.videos.size()+" "+Tr.t("Videos");
            prefs(c).edit().putInt("listSlot",next).putString("listRemote",url).putString("listName",name)
                    .putBoolean("listRoms",!list.indexes.isEmpty()).commit();
            clear(dir(c,1-next));
            return name;
        }catch(Exception e){clear(dir);throw e;}
    }
}
