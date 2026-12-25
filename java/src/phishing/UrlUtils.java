package phishing;

/** Tien ich URL: chuan hoa, lay eTLD+1 (bang public-suffix heuristic), lay path. */
import java.net.URI;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class UrlUtils {

    private UrlUtils() {}

    // Cac hau to 2 cap pho bien (public suffix). Du de nhom eTLD+1 chinh xac.
    private static final Set<String> TWO_LEVEL = new HashSet<>(Arrays.asList(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "net.uk", "sch.uk", "ltd.uk", "plc.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "id.au",
        "co.nz", "net.nz", "org.nz", "govt.nz", "ac.nz",
        "co.jp", "or.jp", "ne.jp", "ac.jp", "go.jp", "com.jp",
        "com.br", "net.br", "org.br", "gov.br",
        "com.mx", "com.ar", "com.co", "com.pe", "com.ve", "com.ec", "com.uy",
        "co.in", "net.in", "org.in", "gen.in", "firm.in", "gov.in",
        "co.za", "org.za", "net.za", "gov.za",
        "com.cn", "net.cn", "org.cn", "gov.cn", "com.tw", "com.hk", "com.sg", "com.my",
        "com.ph", "com.vn", "com.tr", "co.kr", "or.kr", "co.id", "co.th", "co.il",
        "com.pk", "com.sa", "com.eg", "com.ng", "com.gh", "com.ua", "com.pl", "com.ru",
        "co.ke", "co.tz", "co.ug", "co.zw", "com.bd", "com.np", "com.lk"
    ));

    /** Chuan hoa URL: lower, bo fragment, bo trailing slash. */
    public static String normalize(String u) {
        if (u == null) return "";
        String s = u.trim().toLowerCase();
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        if (s.length() > 1 && s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** Lay host (khong port, khong userinfo). */
    public static String host(String url) {
        try {
            URI uri = new URI(url.contains("://") ? url : "http://" + url);
            String h = uri.getHost();
            return h == null ? "" : h.toLowerCase();
        } catch (Exception e) {
            String s = url.toLowerCase();
            int sc = s.indexOf("://");
            if (sc >= 0) s = s.substring(sc + 3);
            int slash = s.indexOf('/');
            if (slash >= 0) s = s.substring(0, slash);
            int at = s.indexOf('@');
            if (at >= 0) s = s.substring(at + 1);
            int colon = s.indexOf(':');
            if (colon >= 0) s = s.substring(0, colon);
            return s;
        }
    }

    /** Lay path (mac dinh "/"). */
    public static String path(String url) {
        try {
            URI uri = new URI(url.contains("://") ? url : "http://" + url);
            String p = uri.getPath();
            return (p == null || p.isEmpty()) ? "/" : p;
        } catch (Exception e) {
            String s = url;
            int sc = s.indexOf("://");
            if (sc >= 0) s = s.substring(sc + 3);
            int slash = s.indexOf('/');
            return slash >= 0 ? s.substring(slash) : "/";
        }
    }

    /** eTLD+1 (registrable domain): vd mail.paypal.com -> paypal.com; a.co.uk -> a.co.uk. */
    public static String etld1(String url) {
        String h = host(url);
        if (h.isEmpty()) return "";
        String[] parts = h.split("\\.");
        if (parts.length < 2) return h;
        String last2 = parts[parts.length - 2] + "." + parts[parts.length - 1];
        if (TWO_LEVEL.contains(last2) && parts.length >= 3) {
            return parts[parts.length - 3] + "." + last2;
        }
        return last2;
    }
}
