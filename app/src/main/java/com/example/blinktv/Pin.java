package com.example.blinktv;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.MessageDigest;

/** 4-digit parent PIN, stored as a SHA-256 hash. ponytail: unsalted 4-digit PIN stops a kid, not an attacker. */
public final class Pin {
    static final int LEN = 4;
    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("pin", Context.MODE_PRIVATE); }
    private static String hash(String p) {
        try {
            StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(p.getBytes())) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static boolean has(Context c) { return sp(c).contains("h"); }
    static void set(Context c, String p) { sp(c).edit().putString("h", hash(p)).apply(); }
    static boolean check(Context c, String p) { return hash(p).equals(sp(c).getString("h", null)); }
}
