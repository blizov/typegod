package com.km.mapper;

import java.io.*;
import java.util.*;

/** Общий формат настроек. Координаты — доли экрана (0..1), клавиши — коды Linux. */
public class Config {
    public static class Step {
        public static final int TAP = 0, HOLD = 1, SWIPE = 2;
        public int type = TAP;
        public int delay = 0, hold = 50, move = 150;     // миллисекунды
        public float x1 = 0.45f, y1 = 0.6f, x2 = 0.45f, y2 = 0.6f;
    }

    public static class Item {
        /** Как обычная кнопка (tap) ведёт себя на экране. */
        public static final int HOLD = 0, TAP = 1, TAP_TAP = 2, DRAG = 3;
        public int mode = HOLD;
        public float slow = 0.6f;       // walk: доля обычной длины, пока зажат тихий шаг
        /** walk: клавиша тихого шага, по умолчанию Shift (в поле key). */
        public int slowKey() { return key == 0 ? 42 : key; }
        public final List<Step> steps = new ArrayList<>(); // только для macro
        public String type;            // tap, joy, walk, look, macro
        public float x, y;
        public float size = 0.12f;     // радиус джойстика, доля высоты
        public float sens = 1.5f;      // мышь: чувствительность; walk: время свайпа, мс
        public int key;                // для tap
        public int[] dirs = {17, 31, 30, 32}; // W S A D
        public Item(String type, float x, float y) { this.type = type; this.x = x; this.y = y; }
    }

    private static final String[] KEY_NAMES = {"Esc","1","2","3","4","5","6","7","8","9","0","-","=",
            "Bksp","Tab","Q","W","E","R","T","Y","U","I","O","P","[","]","Enter","Ctrl",
            "A","S","D","F","G","H","J","K","L",";","'","`","Shift","\\",
            "Z","X","C","V","B","N","M",",",".","/","RShift","*","Alt","Space","Caps",
            "F1","F2","F3","F4","F5","F6","F7","F8","F9","F10"};

    static String keyName(int code) {
        if (code >= 1 && code <= KEY_NAMES.length) return KEY_NAMES[code - 1];
        if (code == 272) return "ЛКМ";
        if (code == 273) return "ПКМ";
        if (code == 274) return "СКМ";
        return code == 0 ? "?" : "#" + code;
    }

    public boolean paused;
    public boolean fixedLook = true;  // обзор всегда на своём пальце
    public boolean pointer = true;   // свой курсор, пока маппер остановлен
    public int toggleKey = 38;         // L
    public final List<Item> items = new ArrayList<>();

    public int macros() {
        int n = 0;
        for (Item i : items) if (i.type.equals("macro")) n++;
        return n;
    }

    public static Config load(File f) {
        Config c = new Config();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            boolean v2 = false;
            while ((line = r.readLine()) != null) {
                String[] p = line.trim().split(" ");
                if (p[0].equals("v")) v2 = true;
                else if (p[0].equals("paused")) c.paused = p[1].equals("1");
                else if (p[0].equals("fixedlook")) c.fixedLook = p[1].equals("1");
                else if (p[0].equals("pointer")) c.pointer = p[1].equals("1");
                else if (p[0].equals("toggle")) c.toggleKey = Integer.parseInt(p[1]);
                else if (p[0].equals("step")) {
                    Step s = new Step();
                    s.delay = Integer.parseInt(p[1]);
                    s.hold = Integer.parseInt(p[2]);
                    s.move = Integer.parseInt(p[3]);
                    s.x1 = Float.parseFloat(p[4]);
                    s.y1 = Float.parseFloat(p[5]);
                    s.x2 = Float.parseFloat(p[6]);
                    s.y2 = Float.parseFloat(p[7]);
                    // в старых файлах типа нет: свайп, если точки разные
                    s.type = p.length > 8 ? Integer.parseInt(p[8])
                            : s.x1 != s.x2 || s.y1 != s.y2 ? Step.SWIPE
                            : s.hold > 100 ? Step.HOLD : Step.TAP;
                    c.items.get(c.items.size() - 1).steps.add(s);
                }
                else if (p.length >= 10 && p.length <= 12) {
                    Item i = new Item(p[0], Float.parseFloat(p[1]), Float.parseFloat(p[2]));
                    i.size = Float.parseFloat(p[3]);
                    i.sens = Float.parseFloat(p[4]);
                    i.key = Integer.parseInt(p[5]);
                    for (int k = 0; k < 4; k++) i.dirs[k] = Integer.parseInt(p[6 + k]);
                    if (p.length >= 11) i.mode = Integer.parseInt(p[10]);
                    if (p.length == 12) i.slow = Float.parseFloat(p[11]);
                    c.items.add(i);
                }
            }
            if (!v2 && c.toggleKey == 59) c.toggleKey = 38;   // старый F1 по умолчанию
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return c;
    }

    public void save(File f) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (PrintWriter w = new PrintWriter(tmp)) {
            w.println("v 2");
            w.println("paused " + (paused ? 1 : 0));
            w.println("fixedlook " + (fixedLook ? 1 : 0));
            w.println("pointer " + (pointer ? 1 : 0));
            w.println("toggle " + toggleKey);
            for (Item i : items) {
                w.println(i.type + " " + i.x + " " + i.y + " " + i.size + " " + i.sens + " " + i.key
                        + " " + i.dirs[0] + " " + i.dirs[1] + " " + i.dirs[2] + " " + i.dirs[3] + " " + i.mode + " " + i.slow);
                for (Step s : i.steps)
                    w.println("step " + s.delay + " " + s.hold + " " + s.move + " "
                            + s.x1 + " " + s.y1 + " " + s.x2 + " " + s.y2 + " " + s.type);
            }
        }
        if (!tmp.renameTo(f)) throw new IOException("rename failed");
    }
}
