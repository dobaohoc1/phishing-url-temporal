# DT089 · Phân loại URL phishing theo thời gian và tránh leakage domain

Đỗ Bảo Học · 1150080135 · 11_ĐH_CNPM2  
Học phần An toàn và Bảo mật hệ thống thông tin · GVHD Phạm Trọng Huynh

Đồ án đo khả năng nhận diện URL phishing ở giai đoạn sau trên những nhóm tên miền chưa xuất hiện trong dữ liệu học. Dữ liệu ban đầu gồm 67.844 URL PhishTank và 60.000 URL tạo từ Tranco. Thời gian của lớp Tranco được mô phỏng. Đơn vị đánh giá chính là URL.

## Kiểm tra nhanh các kết quả đã lưu

Cần Python 3.10 trở lên. Chạy từ thư mục gốc của bản sao repository. Chương trình chỉ dùng thư viện chuẩn, không truy cập các URL trong dữ liệu.

```powershell
python tools/verify_results.py
```

Chương trình đọc các tệp dự đoán theo từng mô hình và seed trong `cuoiki/runs/bench_*`, kiểm tra SHA-256 có xét khác biệt xuống dòng, mã nhóm, ngưỡng và tính lại 12 chỉ số trên mỗi CSV. Kết quả được đối chiếu với [bảng tổng hợp](cuoiki/reports/bench_results.csv). Dòng cuối bắt đầu bằng `OK: 36 CSV` khi tất cả phép kiểm tra đạt. Nếu có lỗi, kiểm tra tên tệp được báo, xem đã tải đủ thư mục runs và có sửa nội dung CSV hay không.

Phép kiểm tra này xác minh kết quả từ dự đoán có sẵn. Nó không thực hiện huấn luyện, dự đoán URL mới hay xác nhận nhãn gốc.

## Chạy thử Java trên Windows

Cài JDK 21, đặt JAVA_HOME đến thư mục JDK và kiểm tra cả java lẫn javac. Dùng tập mẫu trong [data/demo](data/demo) và cấu hình [demo.properties](configs/demo.properties).

```powershell
java -version
javac -version
.\run.bat test
.\run.bat train configs/demo.properties
```

Bản demo Java dùng dữ liệu nhỏ để kiểm tra luồng chạy. Kết quả trong báo cáo về Hybrid được đo trên bộ dữ liệu đầy đủ bằng Python.

## Huấn luyện Python khi có bộ dữ liệu đầy đủ

Tạo bản sao làm việc riêng, bảo toàn thư mục kết quả cũ. Cài môi trường theo [requirements.txt](cuoiki/requirements.txt). Cần đối chiếu phiên bản thực tế với [bản kê thí nghiệm](cuoiki/reports/bench_manifest.json) khi so sánh. Các tệp cần khôi phục từ bản dữ liệu được phép sử dụng gồm:

- `cuoiki/data/processed/dataset.csv` phải khớp mã SHA-256 trong [source_manifest.json](cuoiki/data/processed/source_manifest.json).
- `cuoiki/data/external/phishtank.csv.gz` và `cuoiki/data/external/tranco.zip` phải khớp với bản ghi trong [external_metrics.json](cuoiki/reports/external_metrics.json).
- Giữ lại các tệp nguồn .source.json cùng thư mục. Bản PhishTank mới tải theo ngày có thể khác dữ liệu cũ. Bộ demo không thay thế được các tệp này.

Trên bản sao làm việc, dùng thư mục kết quả mới cho lần huấn luyện. Ví dụ dưới đây chuyển đầu ra cũ của seed 42 sang tên dự phòng nếu có, rồi huấn luyện Hybrid bằng CPU. Nếu đã tồn tại thư mục dự phòng, hãy dùng một bản sao khác.

```powershell
cd cuoiki
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
if (Test-Path runs/bench_hybrid_s42) { Rename-Item runs/bench_hybrid_s42 backup_hybrid_s42 -ErrorAction Stop }
.\.venv\Scripts\python.exe scripts/benchmark_dl.py --cpu --model hybrid --seed 42
```

Mô hình đã học được lưu thành `model.pt` trong thư mục lần chạy. Các trọng số gốc và dữ liệu PhishTank thô không đi kèm bản công khai. Chỉ tái lập đầy đủ được khi có đúng các tài nguyên tương ứng. Nguồn tham khảo [PhishTank](https://phishtank.org/developer_info.php) và [Tranco](https://tranco-list.eu/).

## Đối chiếu tài liệu

- [Danh mục 11 hình, sơ đồ và 29 bảng](docs/INDEX.md) theo số thứ tự trong báo cáo Word.
- [Cấu hình thí nghiệm](cuoiki/configs/bench.json), [mã nguồn](cuoiki/src/phishing_dl), [mã chạy](cuoiki/scripts) và [kết quả](cuoiki/reports).
- [Khoảng tin cậy trên tập chính](cuoiki/reports/bench_test_ci.csv) và [tập ngoài](cuoiki/reports/bench_external_ci.csv).

Hybrid đạt AP trung bình 0,9833 trên tập chính và 0,9534 trên tập ngoài. FPR tại ngưỡng đã chốt tăng từ 0,70% lên 1,38%. Kết quả dùng cho nghiên cứu và hỗ trợ đánh giá ngoại tuyến.
