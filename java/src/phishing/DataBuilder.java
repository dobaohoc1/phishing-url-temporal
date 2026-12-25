package phishing;

/** Builder dataset: ghep PhishTank (phish) + Tranco (benign) -> data/processed/dataset.csv. */
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class DataBuilder {

    private final Random rnd = new Random(42);

    public void run(String rawDir, String outDir) throws Exception {
        String phishPath = rawDir + "/phishtank.csv";
        File pf = new File(phishPath);
        if (!pf.exists()) throw new FileNotFoundException("Thieu " + phishPath);

        List<String[]> phish = new ArrayList<>(); // {url, time}
        try (BufferedReader r = Csv.reader(phishPath)) {
            List<String> header = Csv.parseLine(r.readLine());
            int iUrl = header.indexOf("url");
            int iVer = header.indexOf("verified");
            int iTime = header.indexOf("verification_time");
            String line;
            while ((line = r.readLine()) != null) {
                List<String> c = Csv.parseLine(line);
                if (c.size() <= Math.max(iUrl, Math.max(iVer, iTime))) continue;
                String verified = iVer >= 0 ? c.get(iVer) : "yes";
                if (!"yes".equalsIgnoreCase(verified)) continue;
                String u = c.get(iUrl).trim();
                if (u.isEmpty()) continue;
                phish.add(new String[]{u, c.get(iTime).trim()});
            }
        }
        List<String> times = new ArrayList<>();
        for (String[] p : phish) times.add(p[1]);
        Collections.sort(times);
        System.out.printf("[phish] rows=%d time %s -> %s%n", phish.size(), times.get(0), times.get(times.size() - 1));

        int TOPK = 60000;
        List<String[]> benign = new ArrayList<>();
        File tf = new File(rawDir, "top-1m.csv");
        if (tf.exists()) {
            try (BufferedReader r = Csv.reader(tf.getPath())) {
                String line; int i = 0;
                while ((line = r.readLine()) != null && i < TOPK) {
                    String[] parts = line.split(",");
                    String domain = parts.length > 1 ? parts[1] : parts[0];
                    String t = times.get(rnd.nextInt(times.size()));
                    benign.add(new String[]{"https://" + domain.trim() + "/", t});
                    i++;
                }
            }
            System.out.printf("[benign] tranco top%d rows=%d%n", TOPK, benign.size());
        } else {
            System.out.println("[warn] thieu top-1m.csv, bo qua benign");
        }

        new File(outDir).mkdirs();
        String outPath = outDir + "/dataset.csv";
        try (BufferedWriter w = Csv.writer(outPath)) {
            w.write("url,label,verification_time\n");
            for (String[] p : phish) w.write(Csv.escape(p[0]) + ",1," + p[1] + "\n");
            for (String[] b : benign) w.write(Csv.escape(b[0]) + ",0," + b[1] + "\n");
        }
        int total = phish.size() + benign.size();
        System.out.printf("[unified] -> %s total=%d (phish=%d, benign=%d)%n",
                outPath, total, phish.size(), benign.size());

        Set<String> uniqUrls = new HashSet<>();
        for (String[] p : phish) uniqUrls.add(p[0]);
        for (String[] b : benign) uniqUrls.add(b[0]);
        int dupUrl = total - uniqUrls.size();
        double phishRatio = total > 0 ? (double) phish.size() / total : 0.0;
        String buildDate = java.time.LocalDate.now().toString();

        String manifest = "{\n"
                + "  \"dataset_version\": \"v1-" + buildDate + "\",\n"
                + "  \"sources\": [\"http://data.phishtank.com/data/online-valid.csv\", \"https://tranco-list.eu/top-1m.csv.zip (top 60k)\"],\n"
                + "  \"license_note\": \"PhishTank (Cisco Talos) + Tranco; chi dung hoc thuat offline\",\n"
                + "  \"terms_url\": \"https://phishtank.org/developer_info.php\",\n"
                + "  \"build_date\": \"" + buildDate + "\",\n"
                + "  \"schema\": \"url,label,verification_time (label: 1=phish PhishTank verified, 0=benign Tranco)\",\n"
                + "  \"rows_phish\": " + phish.size() + ",\n"
                + "  \"rows_benign\": " + benign.size() + ",\n"
                + "  \"rows_total\": " + total + ",\n"
                + "  \"quality\": {\n"
                + "    \"dup_url_exact\": " + dupUrl + ",\n"
                + "    \"phish_ratio\": " + String.format("%.4f", phishRatio) + ",\n"
                + "    \"time_min\": \"" + times.get(0) + "\",\n"
                + "    \"time_max\": \"" + times.get(times.size() - 1) + "\"\n"
                + "  },\n"
                + "  \"checksums\": {\n"
                + "    \"sha256_phishtank\": \"" + sha256(phishPath) + "\",\n"
                + "    \"sha256_dataset\": \"" + sha256(outPath) + "\"\n"
                + "  }\n"
                + "}\n";
        try (BufferedWriter w = Csv.writer(rawDir + "/manifest.json")) { w.write(manifest); }
        System.out.println(manifest);
    }

    private static String sha256(String path) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[1 << 20];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
