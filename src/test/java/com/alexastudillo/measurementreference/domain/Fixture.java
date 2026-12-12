package com.alexastudillo.measurementreference.domain;

import java.math.BigInteger;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class Fixture {
    public static final Instant DATE = Instant.parse("2026-01-01T00:00:00Z");

    public static Map<Identifier, Entry> catalog() {
        Map<Identifier, Entry> entries = new HashMap<>();
        Map<String,Kind> kinds = new HashMap<>();
        try (var lines = Files.lines(Path.of("src/main/resources/db/migration/V2__publish_catalog.sql"))) {
            lines.map(String::trim).filter(s -> s.matches("[(][0-9]+, .*"))
                .map(s -> s.substring(1,s.length()-2).replace("'","").split(", "))
                .forEach(row -> add(entries,kinds,row));
        } catch (Exception e) { throw new AssertionError(e); }
        return entries;
    }

    static UUID id(int series, String n) {
        return UUID.fromString("019b76da-a800-7000-800%d-%012d".formatted(series,Integer.parseInt(n)));
    }

    static void add(Map<Identifier, Entry> entries, Map<String,Kind> kinds, String[] r) {
        boolean ref = Boolean.parseBoolean(r[3]);
        if (ref) kinds.put(r[1],new Kind(id(1,r[0]),r[1],r[1].charAt(0)+r[1].substring(1).toLowerCase(Locale.ROOT),
            r[1].equals("TEMPERATURE"),r[2]));
        var unit = new Unit(id(2,r[0]),kinds.get(r[1]),r[2],r[4],r[5].equals("NULL")?null:r[5],true,ref);
        var rule = new Revision(id(7,r[0]),DATE,new BigInteger(r[8]),new BigInteger(r[9]),new BigInteger(r[10]));
        put(entries,new Identifier("CORE",r[2]),unit,rule);
        put(entries,new Identifier("UNECE_REC20",r[6]),unit,rule);
        if (!r[7].equals("NULL")) put(entries,new Identifier("UCUM_CS",r[7]),unit,rule);
        if (r[2].equals("KGM")) put(entries,new Identifier("CORE","KG"),unit,rule);
    }

    static void put(Map<Identifier,Entry> map, Identifier key, Unit unit, Revision rule) {
        map.put(key,new Entry(key,unit,true,rule));
    }
}
