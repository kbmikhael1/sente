package ug.sente.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Money messages waiting for Sente. The SMS receiver adds them, even while Sente is closed; the page reads them
 * (peek), saves them, and only then tells the store to drop them (ack). So a message is never lost between the two.
 */
final class SmsStore {
    private static final String PREFS = "sente_sms";
    private static final String KEY = "queue";
    private static final String NEXT = "next";
    private static final int MAX = 500;

    private SmsStore() {}

    static boolean isMoney(String body) {
        return body != null && body.toUpperCase(Locale.ROOT).contains("UGX");
    }

    static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    static synchronized void add(Context ctx, String body, long when) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            JSONArray q = new JSONArray(p.getString(KEY, "[]"));
            long id = p.getLong(NEXT, 1);
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("text", body);
            o.put("at", iso(when));
            q.put(o);
            // Keep the newest MAX if Sente hasn't been opened for a very long time.
            JSONArray keep = new JSONArray();
            for (int i = Math.max(0, q.length() - MAX); i < q.length(); i++) keep.put(q.get(i));
            p.edit().putString(KEY, keep.toString()).putLong(NEXT, id + 1).apply();
        } catch (JSONException e) {
            p.edit().putString(KEY, "[]").apply();
        }
    }

    static synchronized String peek(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]");
    }

    /** Drops every message with an id up to and including lastId. */
    static synchronized void ack(Context ctx, long lastId) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            JSONArray q = new JSONArray(p.getString(KEY, "[]"));
            JSONArray keep = new JSONArray();
            for (int i = 0; i < q.length(); i++) {
                JSONObject o = q.getJSONObject(i);
                if (o.optLong("id") > lastId) keep.put(o);
            }
            p.edit().putString(KEY, keep.toString()).apply();
        } catch (JSONException e) {
            p.edit().putString(KEY, "[]").apply();
        }
    }
}
