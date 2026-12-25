package phishing;

/** EDA nhanh: imbalance, phan bo thoi gian, host trung. */
import java.io.File;
import java.util.*;

public final class Eda {

    public void run(String path) throws Exception {
        if (!new File(path).exists()) path = "data/processed/dataset.csv";
        if (!new File(path).exists()) {
            System.out.println("Chua co data. Chay build-data truoc.");
            return;
        }
        List<Sample> rows = DataLoader.load(path);
        int n1 = 0;
        List<String> times = new ArrayList<>();
        Map<String, Integer> hostCount = new HashMap<>();
        Map<String, Integer> urlCount = new HashMap<>();
        Set<String> phHosts = new HashSet<>(), beHosts = new HashSet<>();
        for (Sample s : rows) {
            if (s.label == 1) n1++;
            times.add(s.verificationTime);
            String h = UrlUtils.host(s.url);
            hostCount.merge(h, 1, Integer::sum);
            urlCount.merge(s.url, 1, Integer::sum);
            if (s.label == 1) phHosts.add(h); else beHosts.add(h);
        }
        Collections.sort(times);
        System.out.printf("rows=%d phish=%d benign=%d imbalance=%.1f%% phish%n",
                rows.size(), n1, rows.size() - n1, 100.0 * n1 / rows.size());
        System.out.printf("time range: %s -> %s%n", times.get(0), times.get(times.size() - 1));
        System.out.printf("unique hosts: %d%n", hostCount.size());
        int dup = 0;
        for (int v : urlCount.values()) dup += v - 1;
        System.out.printf("dup urls exact: %d%n", dup);

        List<Map.Entry<String, Integer>> top = new ArrayList<>(hostCount.entrySet());
        top.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder sb = new StringBuilder("top hosts: [");
        for (int i = 0; i < Math.min(5, top.size()); i++) {
            sb.append("('").append(top.get(i).getKey()).append("', ").append(top.get(i).getValue()).append(")");
            if (i < Math.min(5, top.size()) - 1) sb.append(", ");
        }
        sb.append("]");
        System.out.println(sb);

        Set<String> inter = new HashSet<>(phHosts);
        inter.retainAll(beHosts);
        System.out.printf("hosts overlap phish-benign: %d (cang thap cang tot)%n", inter.size());
    }
}
