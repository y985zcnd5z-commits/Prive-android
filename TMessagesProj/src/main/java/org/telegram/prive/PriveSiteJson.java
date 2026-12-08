/*
 * Prive+ — unofficial Telegram client. GPL v2 or later.
 * t2849u (M0, Android port of PriveSiteJSON.swift): small JSON helpers for the generic website app runtime — dotted
 * paths, templates, formats, conditions and badge values. Every website describes its screens in its own manifest
 * (/.well-known/prive.json); nothing here knows any website.
 */
package org.telegram.prive;

import android.net.Uri;
import android.text.format.DateUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

public final class PriveSiteJson {
    private PriveSiteJson() {}

    /** "a.b.0.c" in nested objects / arrays. "" or "." = the value itself. JSON null -> null. */
    public static Object get(Object root, String path) {
        if (path == null || path.isEmpty() || ".".equals(path)) return root;
        Object cur = root;
        for (String key : path.split("\\.")) {
            if (key.isEmpty()) continue;
            if (cur instanceof JSONObject) {
                cur = ((JSONObject) cur).opt(key);
            } else if (cur instanceof Map) {
                cur = ((Map<?, ?>) cur).get(key);
            } else if (cur instanceof JSONArray) {
                int i;
                try { i = Integer.parseInt(key); } catch (NumberFormatException e) { return null; }
                JSONArray a = (JSONArray) cur;
                if (i < 0 || i >= a.length()) return null;
                cur = a.opt(i);
            } else {
                return null;
            }
            if (cur == null || cur == JSONObject.NULL) return null;
        }
        return cur;
    }

    public static String string(Object v) {
        if (v == null || v == JSONObject.NULL) return null;
        if (v instanceof String) return (String) v;
        if (v instanceof Boolean) return ((Boolean) v) ? "true" : "false";
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
            return String.valueOf(d);
        }
        return null;
    }

    public static Double number(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) { try { return Double.parseDouble(((String) v).trim()); } catch (Exception e) { return null; } }
        return null;
    }

    public static boolean bool(Object v) {
        if (v == null || v == JSONObject.NULL) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).doubleValue() != 0;
        if (v instanceof String) { String s = (String) v; return !s.isEmpty() && !"0".equals(s) && !"false".equalsIgnoreCase(s); }
        if (v instanceof JSONArray) return ((JSONArray) v).length() > 0;
        if (v instanceof JSONObject) return ((JSONObject) v).length() > 0;
        return true;
    }

    public static String nonEmpty(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /** "{a.b}" and "{a|fmt}" placeholders filled from scopes (first scope that has the path wins). encode = percent-encode values. */
    public static String fill(String t, Object[] scopes, boolean encode) {
        if (t == null) return "";
        if (t.indexOf('{') < 0) return t;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            int close = c == '{' ? t.indexOf('}', i) : -1;
            if (close > 0) {
                String inner = t.substring(i + 1, close);
                String[] parts = inner.split("\\|", 2);
                String p = parts[0].trim();
                Object value = null;
                for (Object s : scopes) { Object v = get(s, p); if (v != null) { value = v; break; } }
                String text = parts.length > 1 ? format(value, parts[1].trim()) : (string(value) == null ? "" : string(value));
                if (encode) text = Uri.encode(text);
                out.append(text);
                i = close + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    public static String fill(String t, Object... scopes) { return fill(t, scopes, false); }

    public static Date date(Object v) {
        Double n = v instanceof String ? null : number(v);
        if (n != null) return new Date((long) (n > 1e11 ? n : n * 1000));
        if (v instanceof String) {
            String s = (String) v;
            Double ns = number(s);
            if (ns != null && s.matches("^\\d{9,}$")) return new Date((long) (ns > 1e11 ? ns : ns * 1000));
            String[] fmts = {"yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd"};
            for (String f : fmts) {
                try { SimpleDateFormat df = new SimpleDateFormat(f, Locale.US); if (f.length() == 10) df.setTimeZone(TimeZone.getTimeZone("UTC")); return df.parse(s); } catch (Exception ignore) {}
            }
        }
        return null;
    }

    public static String format(Object v, String f) {
        switch (f) {
            case "date": case "datetime": case "time": {
                Date d = date(v);
                if (d == null) { String s = string(v); return s == null ? "" : s; }
                DateFormat df = "date".equals(f) ? DateFormat.getDateInstance(DateFormat.MEDIUM)
                        : "time".equals(f) ? DateFormat.getTimeInstance(DateFormat.SHORT) : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
                return df.format(d);
            }
            case "ago": {
                Date d = date(v);
                if (d == null) return "";
                return DateUtils.getRelativeTimeSpanString(d.getTime(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString();
            }
            case "int": { Double n = number(v); return n == null ? "" : String.valueOf(Math.round(n)); }
            case "count": {
                if (v instanceof JSONArray) return String.valueOf(((JSONArray) v).length());
                Double n = number(v); return n == null ? "0" : String.valueOf(n.longValue());
            }
            case "yesno": return v == null ? "" : (bool(v) ? "Yes" : "No");
            case "upper": { String s = string(v); return s == null ? "" : s.toUpperCase(Locale.ROOT); }
            case "lower": { String s = string(v); return s == null ? "" : s.toLowerCase(Locale.ROOT); }
            case "cap": { String s = string(v); return s == null || s.isEmpty() ? "" : s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1); }
            default: { String s = string(v); return s == null ? "" : s; }
        }
    }

    /** Fold case and accents for client-side search. */
    public static String fold(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT);
    }

    // ---- conditions ----

    /** {"path", eq|ne|in|gt|gte|lt|lte|truthy|falsy|exists}, {"all":[]}, {"any":[]}, {"not":{}}. "$me." = the person, "$params." = screen params. Missing = true. */
    public static boolean eval(Object cond, Object item, Object me, Map<String, String> params) {
        if (!(cond instanceof JSONObject)) return true;
        JSONObject c = (JSONObject) cond;
        if (c.length() == 0) return true;
        JSONArray all = c.optJSONArray("all");
        if (all != null) { for (int i = 0; i < all.length(); i++) if (!eval(all.opt(i), item, me, params)) return false; return true; }
        JSONArray any = c.optJSONArray("any");
        if (any != null) { for (int i = 0; i < any.length(); i++) if (eval(any.opt(i), item, me, params)) return true; return false; }
        if (c.has("not")) return !eval(c.opt("not"), item, me, params);
        String path = c.optString("path", "");
        Object value;
        if (path.startsWith("$me.")) value = get(me, path.substring(4));
        else if (path.startsWith("$params.")) value = params == null ? null : params.get(path.substring(8));
        else value = get(item, path);
        if (c.has("eq")) return same(value, c.opt("eq"));
        if (c.has("ne")) return !same(value, c.opt("ne"));
        JSONArray in = c.optJSONArray("in");
        if (in != null) { for (int i = 0; i < in.length(); i++) if (same(value, in.opt(i))) return true; return false; }
        Double g;
        if ((g = number(c.opt("gt"))) != null) { Double n = number(value); return (n == null ? Double.NEGATIVE_INFINITY : n) > g; }
        if ((g = number(c.opt("gte"))) != null) { Double n = number(value); return (n == null ? Double.NEGATIVE_INFINITY : n) >= g; }
        if ((g = number(c.opt("lt"))) != null) { Double n = number(value); return (n == null ? Double.POSITIVE_INFINITY : n) < g; }
        if ((g = number(c.opt("lte"))) != null) { Double n = number(value); return (n == null ? Double.POSITIVE_INFINITY : n) <= g; }
        if (c.has("falsy")) return !bool(value);
        if (c.has("exists")) return value != null;
        return bool(value);
    }

    public static boolean same(Object a, Object b) {
        if (a == JSONObject.NULL) a = null;
        if (b == JSONObject.NULL) b = null;
        if (a == null || b == null) return a == null && b == null;
        if (b instanceof Boolean || a instanceof Boolean) return bool(a) == bool(b);
        if (!(a instanceof String && b instanceof String)) {
            Double x = number(a), y = number(b);
            if (x != null && y != null) return x.doubleValue() == y.doubleValue();
        }
        String sa = string(a), sb = string(b);
        return sa != null && sa.equals(sb);
    }

    // ---- values (badges) ----

    /** A path, {"sum":[..]}, {"length":path}, {"sum_of":{array,field}}, {"first":[..]}. */
    public static Double value(Object spec, Object json) {
        if (spec instanceof String) return number(get(json, (String) spec));
        if (!(spec instanceof JSONObject)) return null;
        JSONObject d = (JSONObject) spec;
        JSONArray sum = d.optJSONArray("sum");
        if (sum != null) {
            double t = 0; boolean any = false;
            for (int i = 0; i < sum.length(); i++) { Double v = value(sum.opt(i), json); if (v != null) { t += v; any = true; } }
            return any ? t : null;
        }
        if (d.opt("length") instanceof String) { Object a = get(json, d.optString("length")); return a instanceof JSONArray ? (double) ((JSONArray) a).length() : null; }
        JSONObject so = d.optJSONObject("sum_of");
        if (so != null) {
            Object a = get(json, so.optString("array", null));
            if (!(a instanceof JSONArray)) return null;
            double t = 0;
            for (int i = 0; i < ((JSONArray) a).length(); i++) { Double v = number(get(((JSONArray) a).opt(i), so.optString("field", null))); if (v != null) t += v; }
            return t;
        }
        JSONArray first = d.optJSONArray("first");
        if (first != null) {
            for (int i = 0; i < first.length(); i++) { Double v = value(first.opt(i), json); if (v != null && v > 0) return v; }
            for (int i = 0; i < first.length(); i++) { Double v = value(first.opt(i), json); if (v != null) return v; }
        }
        return null;
    }

    /** Server message of a failed answer ({message} or {error}), null when there is none. "not_pending" -> "Not pending". */
    public static String errorText(JSONObject json) {
        if (json == null) return null;
        String m = nonEmpty(json.optString("message", null));
        if (m == null && json.opt("error") instanceof String) m = nonEmpty(json.optString("error"));
        if (m == null && json.optJSONObject("error") != null) m = nonEmpty(json.optJSONObject("error").optString("message", null));
        if (m != null && m.matches("^[a-z0-9_]+$")) { String t = m.replace('_', ' '); m = t.substring(0, 1).toUpperCase(Locale.ROOT) + t.substring(1); }
        return m;
    }
}
