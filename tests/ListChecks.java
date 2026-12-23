package com.dockly.launcher;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
public class ListChecks {
    static final String INDEX="https://example.org/genesis/files.xml";
    static InputStream stream(String s){return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));}
    public static void main(String[] args)throws Exception{
        String[] names={"Test (USA) (Pt).zip","Test (Europe) (En).zip","Test (Europe) (Pt).zip","Test (Europe) (Pt) (Rev B).zip","Test (Europe) (Pt) (Beta).zip","Test (World) (Pt).zip","Second (Europe) (De).zip","Second (USA).zip","Third (World).zip","Third (Japan).zip","Other (World) (Ja).zip","../Hidden (USA).zip","Series 2 (USA) (Disc 1).zip","Series 2 (USA) (Disc 2).zip"};
        StringBuilder xml=new StringBuilder("<files>");
        for(String s:names)xml.append("<file source=\"original\" name=\"").append(s).append("\"/>");
        xml.append("</files>");
        for(String locale:new String[]{"es","pt","en"}){
            ArchiveIndex t=new ArchiveIndex(new Locale(locale));
            t.read(Games.sys("md"),INDEX,stream(xml.toString()));
            assert t.selected.size()==5:t.selected.keySet();
            assert t.selected.get("md|test").file.equals(locale.equals("en")?names[1]:names[3]);
            assert t.selected.get("md|second").region==1;
            assert t.selected.get("md|third").region==2;
        }
        String sample="\ufeff[DOCKLY]\r\nname=Test\nversion=1\n[ROMS]\nGENESIS|"+INDEX
              +"\n[iptv]\nBasic|https://example.org/tv.m3u\n[CHANNELS]\nTV|News|https://example.org/news.m3u8|https://example.org/img.png\n"
              +"# ignored\n[VIDEOS]\nVideo|https://example.org/v.mp4";
        DocklyList parsed=DocklyList.parse(sample);
        assert parsed.indexes.size()==1&&parsed.indexes.get(0).name.equals("md");
        assert parsed.playlists.size()==1&&parsed.channels.get(0).group.equals("News");
        assert parsed.videos.get(0).group.equals("Test");
        assert DocklyList.parse(INDEX).indexes.get(0).name.equals("md");
        assert DocklyList.remote("Ab123CdE").equals("https://pastebin.com/raw/Ab123CdE");
        assert DocklyList.remote("https://pastebin.com/Ab123CdE").equals("https://pastebin.com/raw/Ab123CdE");
        for(String bad:new String[]{"[ROMS]\nGENESIS|http://example.org/file.xml","[CHANNELS]\nX|file:///a","[UNKNOWN]\nX","[ROMS]\nWrong|"+INDEX}){
            try {DocklyList.parse(bad);throw new AssertionError();} catch(IOException expected){}
        }
        try {new ArchiveIndex(Locale.US).read(Games.sys("md"),INDEX,stream("<!DOCTYPE files><files/>"));throw new AssertionError();}
        catch(IOException expected){}
        System.out.println("OK");
    }
}
