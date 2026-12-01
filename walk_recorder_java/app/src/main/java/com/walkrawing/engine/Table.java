package com.walkrawing.engine;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 기록 읽기에 쓰는 CSV 하나: 열 이름(앞뒤 공백 제거) → 숫자 열(못 읽는 칸은 NaN).
 * walkmusic/data_io.py와 같은 규칙으로 읽는다.
 */
public final class Table {
    private final List<String> columns;
    private final List<double[]> data;

    public Table(List<String> columns, List<double[]> data) {
        this.columns = columns;
        this.data = data;
    }

    public List<String> getColumns() { return columns; }
    public List<double[]> getData() { return data; }

    /** 행 수 */
    public int getRows() { return data.isEmpty() ? 0 : data.get(0).length; }

    /** 후보 이름 중 있는 열(대소문자 무시). 없으면 null */
    public double[] find(String... cands) {
        Map<String, Integer> lower = new HashMap<>();
        for (int i = 0; i < columns.size(); i++) lower.put(columns.get(i).trim().toLowerCase(), i);
        for (String c : cands) {
            Integer i = lower.get(c.toLowerCase());
            if (i != null) return data.get(i);
        }
        return null;
    }

    public static Table parse(String text) { return parse(new StringReader(text)); }

    /**
     * 한 줄씩 읽어 숫자 열로 바로 쌓는다(2026-11-26: 1시간 기록은 CSV 하나가 30MB를 넘어서, 파일 전체를 글자로 읽고
     * 줄로 쪼개면 폰 메모리가 모자랐다). 빈 줄은 건너뛰고 줄 끝 CR은 뗀다.
     */
    public static Table parse(Reader reader) {
        try (BufferedReader br = reader instanceof BufferedReader ? (BufferedReader) reader : new BufferedReader(reader, 1 << 16)) {
            String line = br.readLine();
            while (line != null && line.isEmpty()) line = br.readLine();
            if (line == null) throw new IllegalStateException("빈 CSV입니다");
            List<String> header = splitCsv(line);
            int cap = 4096;
            double[][] cols = new double[header.size()][cap];
            int n = 0;
            String l;
            while ((l = br.readLine()) != null) {
                if (l.isEmpty()) continue;
                if (n == cap) {
                    cap *= 2;
                    for (int c = 0; c < cols.length; c++) cols[c] = Arrays.copyOf(cols[c], cap);
                }
                List<String> cells = splitCsv(l);
                for (int c = 0; c < header.size(); c++) cols[c][n] = num(c < cells.size() ? cells.get(c) : null);
                n++;
            }
            List<String> names = new ArrayList<>();
            for (String h : header) names.add(h.trim());
            List<double[]> data = new ArrayList<>();
            for (double[] col : cols) data.add(Arrays.copyOf(col, n));
            return new Table(names, data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static double num(String s) {
        if (s == null) return Double.NaN;
        String t = s.trim();
        if (t.isEmpty()) return Double.NaN;
        // 정수(나노초 시각 등)는 long으로 읽은 뒤 바꾼다(pandas int64 → float64와 같은 반올림)
        try { return (double) Long.parseLong(t); } catch (NumberFormatException ignored) { }
        try { return Double.parseDouble(t); } catch (NumberFormatException e) { return Double.NaN; }
    }

    private static List<String> splitCsv(String line) {
        if (line.indexOf('"') < 0) return Arrays.asList(line.split(",", -1));
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') q = !q;
            else if (ch == ',' && !q) { out.add(sb.toString()); sb.setLength(0); }
            else sb.append(ch);
        }
        out.add(sb.toString());
        return out;
    }
}
