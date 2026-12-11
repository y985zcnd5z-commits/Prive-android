package org.telegram.prive;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * t3232 (b29, Mark's real phone on b28i): the live website still answers /prive-api/home in the OLD layout (hero, search, cities,
 * head, profiles: no `header`, no filters). b28i only drew the website look when the site sent it (staged server change, not live),
 * so on a real phone the Home looked like the old app page. This turns an old-layout Home into the website's layout on the
 * phone: site header (logo, theme, coins, language), search, country select, gender chips, city select, filter pills with counts,
 * floating Models' group + back to top. Filters run on the phone over the cards the site sent (the home page plus every city
 * page, so the grid has every model like the website). A site that sends `header` (the new layout) is shown as it is.
 * Generic: no site names in code (the logo is the website's own page title / host).
 */
final class PriveNativeSiteLegacy {
    private PriveNativeSiteLegacy() {}

    /** The site sent the old layout (no header, has a profiles grid). */
    static boolean isLegacy(JSONObject data) {
        if (data == null || data.has("header")) return false;
        JSONArray secs = data.optJSONArray("sections");
        for (int i = 0; secs != null && i < secs.length(); i++) {
            JSONObject s = secs.optJSONObject(i);
            if (s != null && "profiles".equals(s.optString("type"))) return true;
        }
        return false;
    }

    static List<JSONObject> cities(JSONObject data) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray secs = data == null ? null : data.optJSONArray("sections");
        for (int i = 0; secs != null && i < secs.length(); i++) {
            JSONObject s = secs.optJSONObject(i);
            if (s == null || !"cities".equals(s.optString("type"))) continue;
            JSONArray it = s.optJSONArray("items");
            for (int k = 0; it != null && k < it.length(); k++) if (it.optJSONObject(k) != null) out.add(it.optJSONObject(k));
        }
        return out;
    }

    static boolean trans(JSONObject p) {
        if ("trans".equalsIgnoreCase(p.optString("gender"))) return true;
        JSONArray b = p.optJSONArray("badges");
        for (int i = 0; b != null && i < b.length(); i++) { JSONObject x = b.optJSONObject(i); if (x != null && "TRANS".equalsIgnoreCase(x.optString("text"))) return true; }
        return false;
    }

    static String country(JSONObject p) {
        String f = p.optString("flag", "");
        if (f.length() == 2) { String n = new Locale("", f.toUpperCase(Locale.ROOT)).getDisplayCountry(Locale.ENGLISH); if (n != null && !n.isEmpty() && !n.equalsIgnoreCase(f)) return n; }
        return null;
    }

    /**
     * @param data   the site's old-layout Home data
     * @param extra  more cards (city pages), merged after the Home's own cards, no duplicates
     * @param citiesOf slug -> ids of that city's cards (city filter)
     * @param q      the filters picked on the phone (country, gender, city, filter)
     * @param brand  logo text
     */
    static JSONObject adapt(JSONObject data, List<JSONObject> extra, Map<String, List<String>> citiesOf, Map<String, String> q, String brand) {
        try {
            JSONObject out = new JSONObject();
            out.put("title", data.optString("title", "Home"));
            out.put("_legacy", true);
            JSONObject header = new JSONObject();
            header.put("logo", new JSONObject().put("text", brand == null ? "" : brand));
            header.put("theme", true);
            header.put("coins", new JSONObject().put("label", "coins").put("open", new JSONObject().put("web", "/#/wallet")));
            header.put("language", new JSONObject().put("label", "EN").put("open", new JSONObject().put("web", "/#/account/language")));
            out.put("header", header);
            out.put("floating", new JSONArray().put(new JSONObject().put("label", "Models' group").put("icon", "group").put("open", new JSONObject().put("web", "/#/models-group"))));
            out.put("scroll_top", true);

            // all cards: the Home's, then the city pages' (website gallery = every model)
            LinkedHashMap<String, JSONObject> all = new LinkedHashMap<>();
            JSONObject hints = null;
            JSONArray secs = data.optJSONArray("sections");
            JSONObject hero = null, head = null, search = null;
            for (int i = 0; secs != null && i < secs.length(); i++) {
                JSONObject s = secs.optJSONObject(i);
                if (s == null) continue;
                String t = s.optString("type");
                if ("profiles".equals(t)) {
                    hints = s.optJSONObject("layout_hints");
                    JSONArray it = s.optJSONArray("items");
                    for (int k = 0; it != null && k < it.length(); k++) { JSONObject p = it.optJSONObject(k); if (p != null && !all.containsKey(p.optString("id"))) all.put(p.optString("id"), p); }
                } else if ("hero".equals(t)) hero = s;
                else if ("head".equals(t)) head = s;
                else if ("search".equals(t)) search = s;
            }
            if (extra != null) for (JSONObject p : extra) if (p != null && !p.optString("id").isEmpty() && !all.containsKey(p.optString("id"))) all.put(p.optString("id"), p);

            String fCountry = val(q, "country"), fGender = val(q, "gender"), fCity = val(q, "city"), fFilter = val(q, "filter");
            List<JSONObject> base = new ArrayList<>(all.values());
            JSONArray sections = new JSONArray();
            if (hero != null) sections.put(hero);
            if (head != null) sections.put(head);
            sections.put(new JSONObject().put("type", "search").put("placeholder", "Search name or country"));

            // country select
            LinkedHashMap<String, String> countries = new LinkedHashMap<>();
            for (JSONObject p : base) { String c = country(p); if (c != null) countries.put(p.optString("flag").toUpperCase(Locale.ROOT), c); }
            List<Map.Entry<String, String>> cl = new ArrayList<>(countries.entrySet());
            java.util.Collections.sort(cl, (a, b) -> a.getValue().compareTo(b.getValue()));
            JSONArray co = new JSONArray().put(opt("All countries", "", fCountry.isEmpty()));
            for (Map.Entry<String, String> e : cl) co.put(opt(e.getValue(), e.getKey(), e.getKey().equals(fCountry)));
            sections.put(new JSONObject().put("type", "select").put("id", "country").put("param", "country").put("label", "All countries").put("options", co));

            // gender chips
            int favs = 0;
            for (JSONObject p : base) if (p.optBoolean("favorite")) favs++;
            sections.put(new JSONObject().put("type", "chips").put("id", "gender").put("label", "Gender").put("param", "gender").put("items", new JSONArray()
                    .put(opt("All", "", fGender.isEmpty())).put(opt("Female", "female", "female".equals(fGender))).put(opt("Trans", "trans", "trans".equals(fGender)))
                    .put(opt("Favorites", "favorites", "favorites".equals(fGender)).put("icon", "heart").put("count", String.valueOf(favs)))));

            // city select (the site's city list)
            JSONArray cityOpts = new JSONArray().put(opt("All cities", "", fCity.isEmpty()));
            for (JSONObject c : cities(data)) cityOpts.put(opt(c.optString("name"), c.optString("slug"), c.optString("slug").equals(fCity)).put("count", String.valueOf(c.optInt("count"))));
            if (cityOpts.length() > 1) sections.put(new JSONObject().put("type", "select").put("id", "city").put("eyebrow", "City").put("label", "Choose a city").put("param", "city").put("options", cityOpts));

            // filter pills with counts (counts follow the other filters, like the website)
            List<JSONObject> pre = new ArrayList<>();
            for (JSONObject p : base) if (pass(p, fCountry, fGender, fCity, "", citiesOf)) pre.add(p);
            int online = 0, hot = 0, tier = 0;
            for (JSONObject p : pre) { if (p.optBoolean("online")) online++; if (p.optJSONObject("footer_pill") != null) hot++; if (p.optString("tier").length() > 0) tier++; }
            JSONArray pills = new JSONArray()
                    .put(opt("Online now", "online", "online".equals(fFilter)).put("dot", "green").put("count", String.valueOf(online)))
                    .put(opt("Hot videos", "hot", "hot".equals(fFilter)).put("icon", "video").put("count", String.valueOf(hot)))
                    .put(opt("Tier", "tier", "tier".equals(fFilter)).put("icon", "diamond").put("count", String.valueOf(tier)));
            sections.put(new JSONObject().put("type", "pills").put("id", "filters").put("param", "filter").put("items", pills));

            JSONArray items = new JSONArray();
            for (JSONObject p : pre) if (pass(p, "", "", "", fFilter, citiesOf)) items.put(p);
            JSONObject grid = new JSONObject().put("type", "profiles").put("layout", "grid").put("items", items);
            if (hints != null) grid.put("layout_hints", hints);
            sections.put(grid);
            out.put("sections", sections);
            return out;
        } catch (Throwable t) {
            PriveDebugLog.log("nativesite: legacy home adapt failed " + t.getClass().getSimpleName());
            return data;
        }
    }

    private static String val(Map<String, String> q, String k) { String v = q == null ? null : q.get(k); return v == null ? "" : v; }

    private static JSONObject opt(String label, String value, boolean sel) throws Exception {
        return new JSONObject().put("label", label).put("value", value).put("selected", sel);
    }

    private static boolean pass(JSONObject p, String country, String gender, String city, String filter, Map<String, List<String>> citiesOf) {
        if (!country.isEmpty() && !country.equalsIgnoreCase(p.optString("flag"))) return false;
        if ("favorites".equals(gender) && !p.optBoolean("favorite")) return false;
        if ("trans".equals(gender) && !trans(p)) return false;
        if ("female".equals(gender) && trans(p)) return false;
        if (!city.isEmpty()) { List<String> ids = citiesOf == null ? null : citiesOf.get(city); if (ids == null || !ids.contains(p.optString("id"))) return false; }
        if ("online".equals(filter) && !p.optBoolean("online")) return false;
        if ("hot".equals(filter) && p.optJSONObject("footer_pill") == null) return false;
        if ("tier".equals(filter) && p.optString("tier").isEmpty()) return false;
        return true;
    }

    /** Logo text: the website's own page title before ':' / ' - ' / ' | ', else its host name. */
    static String brand(String pageTitle, String origin) {
        String t = pageTitle == null ? "" : pageTitle.trim();
        for (String sep : new String[]{":", " - ", " | ", " · ", " — ", " – "}) { int i = t.indexOf(sep); if (i > 0) t = t.substring(0, i).trim(); }
        if (!t.isEmpty() && t.length() <= 24 && !t.startsWith("http")) return t;
        try {
            String h = android.net.Uri.parse(origin).getHost();
            if (h == null) return "";
            if (h.startsWith("www.")) h = h.substring(4);
            int d = h.indexOf('.');
            String n = d > 0 ? h.substring(0, d) : h;
            return n.isEmpty() ? "" : Character.toUpperCase(n.charAt(0)) + n.substring(1);
        } catch (Throwable e) { return ""; }
    }
}
