package com.dockly.launcher;

import java.io.*;
import java.net.*;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Small, attributed introductions for the selected game only. */
final class GameSummary {
    final String language, text, link;
    GameSummary(String lang,String extract,long id){
        language=lang;
        text=extract;
        link="https://"+lang+".wikipedia.org/?curid="+id;
    }

    static String brief(String text,int max){
        if(text.length()<=max)return text;
        int stop=-1;
        for(int i=0;i<max;i++){
            char c=text.charAt(i);
            if((c=='.'||c=='!'||c=='?')&&Character.isWhitespace(text.charAt(i+1)))stop=i+1;
        }
        if(stop>=50)return text.substring(0,stop);
        int space=text.lastIndexOf(' ',max);
        return text.substring(0,space>0?space:max).trim()+"…";
    }

    private static String title(String name){
        return name.replaceFirst("(?i)^(.+), (The|A|An)$","$2 $1").trim();
    }

    static GameSummary lookup(File cache, Games.Game game, String lang, String key)throws Exception {
        File dir=new File(cache,"game-intros");
        File file=new File(dir,lang+"-"+key);
        if(file.isFile()&&System.currentTimeMillis()-file.lastModified()<14L*86400000){
            try(DataInputStream in=new DataInputStream(new FileInputStream(file))){
                return new GameSummary(in.readUTF(),in.readUTF(),in.readLong());
            }catch(IOException ignored){}
        }
        String name=title(game.name);
        if(name.isEmpty()||name.contains("|")||name.length()>180)return null;
        for(String code:lang.equals("en")?new String[]{"en"}:new String[]{lang,"en"}){
            if(Thread.currentThread().isInterrupted())return null;
            String suffix=code.equals("es")?"videojuego":code.equals("pt")?"jogo eletrônico":"video game";
            String titles=name+" ("+suffix+")|"+name;
            if(code.equals("pt"))titles+="|"+name+" (jogo)";
            String endpoint="https://"+code+".wikipedia.org/w/api.php?action=query&format=json&formatversion=2"
                    +"&prop=extracts%7Cpageprops&ppprop=disambiguation&exintro=1&explaintext=1&exchars=560&exlimit=4&redirects=1&titles="
                    +URLEncoder.encode(titles,"UTF-8");
            HttpURLConnection c=(HttpURLConnection)new URL(endpoint).openConnection();
            c.setRequestProperty("User-Agent","DocklyLauncher/"+BuildConfig.VERSION_NAME+" (https://github.com/ryzyder/Dockly-Launcher)");
            c.setConnectTimeout(4000);c.setReadTimeout(5000);
            try{
                if(c.getResponseCode()!=200)return null;
                JSONObject result;
                try(InputStream in=c.getInputStream()){
                    ByteArrayOutputStream body=new ByteArrayOutputStream();
                    ListSource.copy(in,body,65536);
                    result=new JSONObject(body.toString("UTF-8"));
                }
                if(!result.has("query"))continue;
                JSONArray pages=result.getJSONObject("query").getJSONArray("pages");
                for(int i=0;i<pages.length();i++){
                    JSONObject p=pages.getJSONObject(i), props=p.optJSONObject("pageprops");
                    if(p.has("missing")||(props!=null&&props.has("disambiguation")))continue;
                    String text=p.optString("extract","").replaceAll("\\s+"," ").trim();
                    long id=p.optLong("pageid",0);
                    String start=text.substring(0,Math.min(240,text.length())).toLowerCase(Locale.ROOT);
                    if(id<=0 || !start.matches(".*\\b(video ?game|jogo|jogos|videojuegos?|game|arcade|videogame|série de jogos|juego de plataformas|juego de acción)\\b.*"))continue;
                    if(!p.optString("title","").toLowerCase(Locale.ROOT).contains(suffix)
                            && start.matches(".*\\b(film|movie|película|filme|album|álbum|television|serie de televisión)\\b.*")
                            && !start.matches(".*\\b(plataformas|platform|megadrive|mega drive|sega|nintendo)\\b.*"))continue;
                    dir.mkdirs();
                    try{
                        File[] old=dir.listFiles();
                        if(old!=null&&old.length>=256){
                            File oldest=old[0];
                            for(File entry:old)if(entry.lastModified()<oldest.lastModified())oldest=entry;
                            oldest.delete();
                        }
                        try(DataOutputStream out=new DataOutputStream(new FileOutputStream(file))){
                            out.writeUTF(code);out.writeUTF(text);out.writeLong(id);
                        }
                    }catch(IOException ignored){}
                    return new GameSummary(code,text,id);
                }
            }finally{c.disconnect();}
        }
        return null;
    }
}
