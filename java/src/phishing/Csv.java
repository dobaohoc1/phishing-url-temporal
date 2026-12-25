package phishing;

/** Doc/ghi CSV co xu ly dau ngoac kep (RFC4180 co ban). */
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class Csv {

    private Csv() {}

    /** Tach 1 dong CSV thanh cac truong, ho tro truong duoc boc trong "". */
    public static List<String> parseLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    /** Boc truong neu can (co dau phay, ngoac kep, xuong dong). */
    public static String escape(String s) {
        if (s == null) s = "";
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    public static BufferedReader reader(String path) throws IOException {
        return new BufferedReader(new InputStreamReader(new FileInputStream(path), StandardCharsets.UTF_8));
    }

    public static BufferedWriter writer(String path) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(path), StandardCharsets.UTF_8));
    }

    /** Doc tat ca dong, tra ve (header, rows). */
    public static List<List<String>> readAll(String path) throws IOException {
        List<List<String>> all = new ArrayList<>();
        try (BufferedReader r = reader(path)) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!line.isEmpty()) all.add(parseLine(line));
            }
        }
        return all;
    }
}
