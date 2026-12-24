package ir.localcast.sender;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

public final class PlaylistStore {
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("localcast_playlist_v2", Context.MODE_PRIVATE);
    }

    public static List<MediaEntry> loadItems(Context c) {
        List<MediaEntry> result = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("items_json", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                MediaEntry e = MediaEntry.fromJson(o);
                if (!e.id.trim().isEmpty() && !e.uri.trim().isEmpty()) result.add(e);
            }
        } catch (Exception ignored) {}
        return result;
    }

    public static void saveItems(Context c, List<MediaEntry> items) {
        JSONArray arr = new JSONArray();
        for (MediaEntry e : items) arr.put(e.toJson());
        prefs(c).edit().putString("items_json", arr.toString()).apply();
    }

    public static List<String> loadFolders(Context c) {
        Set<String> set = new LinkedHashSet<>();
        set.add("عمومی");
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("folders_json", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String n = arr.optString(i).trim();
                if (!n.isEmpty()) set.add(n);
            }
        } catch (Exception ignored) {}
        for (MediaEntry e : loadItems(c)) {
            if (!e.folder.trim().isEmpty()) set.add(e.folder.trim());
        }
        return new ArrayList<>(set);
    }

    public static void saveFolders(Context c, List<String> folders) {
        Set<String> clean = new LinkedHashSet<>();
        clean.add("عمومی");
        for (String f : folders) if (f != null && !f.trim().isEmpty()) clean.add(f.trim());
        prefs(c).edit().putString("folders_json", new JSONArray(clean).toString()).apply();
    }

    public static String getActiveId(Context c) {
        String id = prefs(c).getString("active_id", null);
        return (id == null || id.trim().isEmpty()) ? null : id;
    }

    public static void setActiveId(Context c, String id) {
        prefs(c).edit().putString("active_id", id == null ? "" : id).apply();
    }

    public static MediaEntry findExactById(Context c, String id) {
        for (MediaEntry e : loadItems(c)) if (e.id.equals(id)) return e;
        return null;
    }

    public static MediaEntry findById(Context c, String id) {
        List<MediaEntry> items = loadItems(c);
        if (items.isEmpty()) return null;
        for (String wanted : new String[]{id, getActiveId(c)}) {
            for (MediaEntry e : items) if (e.id.equals(wanted)) return e;
        }
        return items.get(0);
    }
}
