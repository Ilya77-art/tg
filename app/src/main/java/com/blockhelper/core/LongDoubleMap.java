package com.blockhelper.core;

import java.util.Arrays;

/** Простая хеш-таблица long -> double с открытой адресацией (без упаковки в объекты). */
final class LongDoubleMap {
    private long[] keys;
    private double[] vals;
    private boolean[] used;
    private int size, mask;

    LongDoubleMap(int capacityPow2) {
        alloc(capacityPow2);
    }

    private void alloc(int cap) {
        keys = new long[cap];
        vals = new double[cap];
        used = new boolean[cap];
        mask = cap - 1;
        size = 0;
    }

    private static int hash(long k) {
        k ^= (k >>> 33);
        k *= 0xff51afd7ed558ccdL;
        k ^= (k >>> 33);
        k *= 0xc4ceb9fe1a85ec53L;
        k ^= (k >>> 33);
        return (int) k;
    }

    void clear() {
        if (size > 0) {
            Arrays.fill(used, false);
            size = 0;
        }
    }

    int size() {
        return size;
    }

    /** Возвращает значение или NaN, если ключа нет. */
    double get(long k) {
        int i = hash(k) & mask;
        while (used[i]) {
            if (keys[i] == k) return vals[i];
            i = (i + 1) & mask;
        }
        return Double.NaN;
    }

    void put(long k, double v) {
        if ((size + 1) * 2 > keys.length) grow();
        int i = hash(k) & mask;
        while (used[i]) {
            if (keys[i] == k) {
                vals[i] = v;
                return;
            }
            i = (i + 1) & mask;
        }
        used[i] = true;
        keys[i] = k;
        vals[i] = v;
        size++;
    }

    private void grow() {
        long[] ok = keys;
        double[] ov = vals;
        boolean[] ou = used;
        alloc(ok.length * 2);
        for (int i = 0; i < ok.length; i++) if (ou[i]) put(ok[i], ov[i]);
    }
}
