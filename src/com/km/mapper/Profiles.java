package com.km.mapper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Сохранённые конфиги: раскладка в *.cfg, имя рядом в *.name. */
final class Profiles {
    static final class Profile {
        final File file;
        final String name;
        Profile(File file, String name) { this.file = file; this.name = name; }
    }

    private final File dir;

    Profiles(File dir) {
        this.dir = dir;
        dir.mkdirs();
    }

    List<Profile> list() {
        List<Profile> out = new ArrayList<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".cfg"));
        if (files == null) return out;
        Arrays.sort(files);
        List<String> order = order();   // новые, которых в списке ещё нет, идут в конец
        Arrays.sort(files, java.util.Comparator.comparingInt((File f) -> {
            int i = order.indexOf(f.getName());
            return i < 0 ? Integer.MAX_VALUE : i;
        }));
        for (File f : files) {
            String name;
            try {
                name = new String(Files.readAllBytes(nameOf(f).toPath()), StandardCharsets.UTF_8);
            } catch (IOException e) {
                name = "Без имени";
            }
            out.add(new Profile(f, name));
        }
        return out;
    }

    private List<String> order() {
        try {
            return Files.readAllLines(new File(dir, "order.txt").toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) { return new ArrayList<>(); }
    }

    void move(String from, String to) {
        List<String> names = new ArrayList<>();
        for (Profile p : list()) names.add(p.file.getName());
        int target = names.indexOf(to);
        if (target < 0 || !names.remove(from)) return;
        names.add(target, from);
        try {
            Files.write(new File(dir, "order.txt").toPath(), names, StandardCharsets.UTF_8);
        } catch (IOException ignored) { }
    }

    void create(String name, Config layout) throws IOException {
        long id = System.currentTimeMillis();
        File f = new File(dir, id + ".cfg");
        while (f.exists()) f = new File(dir, ++id + ".cfg");
        rename(f, name);
        layout.save(f);
    }

    /** Файл пишется как есть: незнакомые строки из другой версии не теряются. */
    void add(String name, byte[] data) throws IOException {
        long id = System.currentTimeMillis();
        File f = new File(dir, id + ".cfg");
        while (f.exists()) f = new File(dir, ++id + ".cfg");
        rename(f, name);
        Files.write(f.toPath(), data);
    }

    void rename(File profile, String name) throws IOException {
        Files.write(nameOf(profile).toPath(), name.getBytes(StandardCharsets.UTF_8));
    }

    void delete(File profile) throws IOException {
        Files.delete(profile.toPath());
        Files.deleteIfExists(nameOf(profile).toPath());
    }

    private static File nameOf(File profile) {
        return new File(profile.getPath().replaceAll("\\.cfg$", ".name"));
    }
}
