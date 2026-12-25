package phishing;

/** Mot mau URL: url, nhan, thoi gian + cac truong dan xuat (url_norm, etld1, path). */
public class Sample {
    public String url;
    public int label;              // 1 = phishing, 0 = benign
    public String verificationTime; // ISO 8601
    public String urlNorm;
    public String etld1;
    public String path;

    public Sample(String url, int label, String verificationTime) {
        this.url = url;
        this.label = label;
        this.verificationTime = verificationTime;
    }

    @Override
    public String toString() {
        return url + "," + label + "," + verificationTime;
    }
}
