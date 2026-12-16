package com.dockly.launcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/** Datos del apartado Juegos: sistemas, emuladores conocidos, clasificación de archivos y lista guardada. Sin contenido propio. */
final class Games {
    static final int RETRO = 0, OTHER = 1;

    static String[] split(String s) { return s.isEmpty() ? new String[0] : s.split(","); }

    static final class Sys {
        final String id, name, thumb; final int color; final String[] exts, amb, keys, cores, emus;
        Sys(String id, String name, String thumb, int color, String exts, String amb, String keys, String cores, String emus) {
            this.id = id; this.name = name; this.thumb = thumb; this.color = color;
            this.exts = split(exts); this.amb = split(amb); this.keys = split(keys); this.cores = split(cores); this.emus = split(emus);
        }
    }

    static final class Emu {
        final String id, label, cls, action, extra; final String[] pkgs; final int kind; final boolean extraUri;
        Emu(String id, String label, String pkgs, int kind, String cls, String action, String extra, boolean extraUri) {
            this.id = id; this.label = label; this.pkgs = split(pkgs); this.kind = kind;
            this.cls = cls; this.action = action; this.extra = extra; this.extraUri = extraUri;
        }
    }

    static final class Game {
        String sys, name, file, uri, path; int art;       // art: 0 sin buscar, 1 con carátula, 2 sin carátula
        String key() { return sys + "|" + file; }
    }

    static final Sys[] SYSTEMS = {
        new Sys("nes", "Nintendo NES", "Nintendo - Nintendo Entertainment System", 0xFFB5352F, "nes,fds,unf,unif", "", "nes,famicom", "fceumm,nestopia", "emucore,retroarch"),
        new Sys("snes", "Super Nintendo", "Nintendo - Super Nintendo Entertainment System", 0xFF6B4FA0, "sfc,smc,fig,swc", "", "snes,superfamicom,supernintendo", "snes9x,bsnes", "emucore,retroarch"),
        new Sys("gb", "Game Boy", "Nintendo - Game Boy", 0xFF5C7A3A, "gb", "", "gb,gameboy", "gambatte,mgba", "emucore,retroarch"),
        new Sys("gbc", "Game Boy Color", "Nintendo - Game Boy Color", 0xFF2E8B8B, "gbc", "", "gbc,gameboycolor", "gambatte,mgba", "emucore,retroarch"),
        new Sys("gba", "Game Boy Advance", "Nintendo - Game Boy Advance", 0xFF3B5BA8, "gba", "", "gba,gameboyadvance", "mgba,gpsp", "emucore,retroarch"),
        new Sys("n64", "Nintendo 64", "Nintendo - Nintendo 64", 0xFF2F7D5B, "n64,z64,v64", "", "n64,nintendo64", "mupen64plus_next_gles3", "retroarch,mupen64fz"),
        new Sys("nds", "Nintendo DS", "Nintendo - Nintendo DS", 0xFF4A6FA5, "nds", "", "nds,nintendods", "melonds,desmume", "melonds,drastic,retroarch"),
        new Sys("gc", "GameCube", "Nintendo - GameCube", 0xFF5B4B9A, "gcm,gcz,rvz", "iso,ciso", "gc,gamecube", "", "dolphin"),
        new Sys("wii", "Wii", "Nintendo - Wii", 0xFF3A8FB7, "wbfs,wad", "iso,rvz", "wii", "", "dolphin"),
        new Sys("md", "Mega Drive / Genesis", "Sega - Mega Drive - Genesis", 0xFF222B45, "md,gen,smd", "bin", "megadrive,genesis,md", "genesis_plus_gx,picodrive", "emucore,retroarch"),
        new Sys("sms", "Master System", "Sega - Master System - Mark III", 0xFF8A2D2D, "sms", "", "mastersystem,sms", "genesis_plus_gx,picodrive", "emucore,retroarch"),
        new Sys("gg", "Game Gear", "Sega - Game Gear", 0xFF3D3D8A, "gg", "", "gamegear,gg", "genesis_plus_gx", "emucore,retroarch"),
        new Sys("saturn", "Saturn", "Sega - Saturn", 0xFF4F5D75, "", "cue,chd,iso", "saturn", "yabasanshiro", "yaba,retroarch"),
        new Sys("dc", "Dreamcast", "Sega - Dreamcast", 0xFFC46A1A, "gdi,cdi", "chd,cue", "dreamcast,dc", "flycast", "flycast,redream,retroarch"),
        new Sys("psx", "PlayStation", "Sony - PlayStation", 0xFF566573, "pbp", "cue,chd,iso,bin,img,ccd,mdf", "psx,ps1,playstation,psone", "pcsx_rearmed,mednafen_psx_hw", "duckstation,retroarch"),
        new Sys("ps2", "PlayStation 2", "Sony - PlayStation 2", 0xFF1F3A68, "", "iso,chd,cso,bin", "ps2,playstation2", "", "nethersx2"),
        new Sys("psp", "PSP", "Sony - PlayStation Portable", 0xFF2B2B2B, "cso", "iso,pbp", "psp", "ppsspp", "ppsspp,retroarch"),
        new Sys("pce", "PC Engine", "NEC - PC Engine - TurboGrafx 16", 0xFFB8860B, "pce", "cue,chd", "pce,pcengine,turbografx", "mednafen_pce_fast", "retroarch"),
        new Sys("a2600", "Atari 2600", "Atari - 2600", 0xFF8B5A2B, "a26", "bin", "atari2600,2600,atari", "stella", "retroarch"),
        new Sys("arcade", "Arcade", "MAME", 0xFF7A1F5C, "", "zip,7z", "arcade,mame,fbneo,neogeo,cps", "fbneo,mame2003_plus", "retroarch"),
    };

    static final Emu[] EMUS = {
        // Complemento de Dockly (fork de RetroArch sin menús, núcleos incluidos); mismos extras de intent que RetroArch.
        new Emu("emucore", "Dockly EmuCore", "com.dockly.emucore", RETRO, null, null, null, false),
        new Emu("retroarch", "RetroArch", "com.retroarch,com.retroarch.aarch64,com.retroarch.ra32", RETRO, null, null, null, false),
        new Emu("dolphin", "Dolphin", "org.dolphinemu.dolphinemu", OTHER, "org.dolphinemu.dolphinemu.ui.main.MainActivity", "android.intent.action.VIEW", "AutoStartFile", false),
        new Emu("ppsspp", "PPSSPP", "org.ppsspp.ppsspp,org.ppsspp.ppssppgold", OTHER, "org.ppsspp.ppsspp.PpssppActivity", "android.intent.action.VIEW", null, false),
        new Emu("duckstation", "DuckStation", "com.github.stenzek.duckstation", OTHER, "com.github.stenzek.duckstation.EmulationActivity", "android.intent.action.MAIN", "bootPath", false),
        new Emu("nethersx2", "NetherSX2 / AetherSX2", "xyz.aethersx2.android", OTHER, "xyz.aethersx2.android.EmulationActivity", "android.intent.action.MAIN", "bootPath", false),
        new Emu("flycast", "Flycast", "com.flycast.emulator", OTHER, "com.flycast.emulator.MainActivity", "android.intent.action.VIEW", null, false),
        new Emu("melonds", "melonDS", "me.magnum.melonds", OTHER, "me.magnum.melonds.ui.emulator.EmulatorActivity", "me.magnum.melonds.LAUNCH_ROM", "uri", true),
        new Emu("drastic", "DraStic", "com.dsemu.drastic", OTHER, null, "android.intent.action.VIEW", null, false),
        new Emu("mupen64fz", "Mupen64Plus FZ", "org.mupen64plusae.v3.fzurita", OTHER, null, "android.intent.action.VIEW", null, false),
        new Emu("yaba", "Yaba Sanshiro", "org.devmiyax.yabasanshioro2", OTHER, null, "android.intent.action.VIEW", null, false),
        new Emu("redream", "Redream", "io.recompiled.redream", OTHER, null, "android.intent.action.VIEW", null, false),
    };

    static Sys sys(String id) { for (Sys s : SYSTEMS) if (s.id.equals(id)) return s; return null; }
    static Emu emu(String id) { for (Emu e : EMUS) if (e.id.equals(id)) return e; return null; }

    static String norm(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) { char c = Character.toLowerCase(s.charAt(i)); if (Character.isLetterOrDigit(c)) b.append(c); }
        return b.toString();
    }

    static boolean has(String[] a, String v) { for (String x : a) if (x.equals(v)) return true; return false; }

    /** Sistema según carpeta (palabras clave) y extensión. folders = nombres de las carpetas que contienen el archivo. */
    static Sys classify(String fileName, List<String> folders) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) return null;
        String ext = fileName.substring(dot + 1).toLowerCase();
        for (int i = folders.size() - 1; i >= 0; i--) {              // la carpeta más cercana al archivo manda
            String seg = norm(folders.get(i));
            if (seg.isEmpty()) continue;
            Sys best = null; int bestScore = 0;                     // gana la palabra clave más específica (la más larga)
            for (Sys s : SYSTEMS) {
                if (!has(s.exts, ext) && !has(s.amb, ext) && !ext.equals("zip") && !ext.equals("7z")) continue;
                for (String k : s.keys) {
                    String nk = norm(k);
                    int score = seg.equals(nk) ? 1000 + nk.length() : (nk.length() >= 5 && seg.contains(nk)) ? nk.length() : 0;
                    if (score > bestScore) { bestScore = score; best = s; }
                }
            }
            if (best != null) return best;
        }
        for (Sys s : SYSTEMS) if (has(s.exts, ext)) return s;       // extensión inequívoca
        return null;
    }

    /** Nombre para mostrar: sin extensión ni etiquetas (…) […]. */
    static String display(String raw) {
        StringBuilder b = new StringBuilder(); int depth = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '(' || c == '[') depth++;
            else if (c == ')' || c == ']') { if (depth > 0) depth--; }
            else if (depth == 0) b.append(c == '_' ? ' ' : c);
        }
        StringBuilder sp = new StringBuilder(); boolean last = false;
        for (int i = 0; i < b.length(); i++) {
            char c = b.charAt(i);
            if (c == ' ') { if (!last) sp.append(c); last = true; } else { sp.append(c); last = false; }
        }
        String r = sp.toString().trim();
        return r.isEmpty() ? raw : r;
    }

    static File store(File filesDir) { return new File(filesDir, "games.json"); }

    static List<Game> load(File filesDir) {
        List<Game> out = new ArrayList<>();
        File f = store(filesDir);
        if (!f.exists()) return out;
        try (FileInputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            JSONArray a = new JSONArray(bo.toString("UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Game g = new Game();
                g.sys = o.optString("s"); g.name = o.optString("n"); g.file = o.optString("f");
                g.uri = o.optString("u"); g.path = o.optString("p"); g.art = o.optInt("a", 0);
                if (Games.sys(g.sys) != null) out.add(g);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static void save(File filesDir, List<Game> list) {
        try {
            JSONArray a = new JSONArray();
            for (Game g : list) {
                JSONObject o = new JSONObject();
                o.put("s", g.sys); o.put("n", g.name); o.put("f", g.file); o.put("u", g.uri); o.put("p", g.path); o.put("a", g.art);
                a.put(o);
            }
            try (FileOutputStream fo = new FileOutputStream(store(filesDir))) { fo.write(a.toString().getBytes("UTF-8")); }
        } catch (Exception ignored) { }
    }
}
