# Attendance Check System (Deep Learning & Cloud DB Edition)

Hệ thống điểm danh tự động 2 lớp bảo mật (2FA) kết hợp quét mã QR Code và nhận diện khuôn mặt thời gian thực bằng Học Sâu (Deep Learning), sử dụng cơ sở dữ liệu đám mây Supabase.

---

## 🛠️ Tech Stack & Công nghệ tích hợp

*   **Ngôn ngữ chính**: Java 17+
*   **Giao diện người dùng (GUI)**: JavaFX (OpenJFX 21)
*   **Quản lý mã nguồn & Thư viện**: Apache Maven
*   **Trí tuệ nhân tạo (AI)**:
    *   **Phát hiện khuôn mặt**: Haar Cascade Classifier (tối ưu hóa Spatial Quantization).
    *   **Nhận diện khuôn mặt**: Mô hình Học Sâu **SFace** (`face_recognition_sface_2021dec.onnx`) thông qua JavaCV (OpenCV wrapper).
*   **Cơ sở dữ liệu (Database)**: **Supabase** (PostgreSQL Cloud) hoặc PostgreSQL Local.
*   **Connection Pool**: **HikariCP** (Tối ưu kết nối Cloud, chống trễ mạng).
*   **Quét QR Code**: ZXing (Zebra Crossing).

---

## ⚡ Các Tính Năng Đột Phá & Tối Ưu Hiệu Năng

1.  **Nhận diện khuôn mặt bằng Deep Learning (SFace)**:
    *   Thay thế thuật toán LBPH cũ kỹ bằng mô hình học sâu hiện đại.
    *   **Không cần huấn luyện lại**: Khi có người dùng mới, hệ thống tự động sinh vector đặc trưng (128-dimensional embedding) và lưu thẳng lên database. Không cần file `model.yml`.
    *   So khớp bằng khoảng cách góc **Cosine Similarity** trên RAM (`conf >= 0.36`) với thời gian phản hồi cực nhanh (<0.1ms).
    *   Tự động tải file mô hình ONNX từ OpenCV Zoo khi chạy lần đầu.
2.  **Đa luồng bất đồng bộ (Producer-Consumer)**:
    *   Tách biệt hoàn toàn luồng ghi hình camera (Producer), luồng xử lý AI (Consumer) và luồng giao diện (JavaFX Application Thread).
    *   Đảm bảo camera hiển thị mượt mà ở mức **30 FPS** ổn định, không giật lag.
3.  **Tối ưu tài nguyên hệ thống**:
    *   **Spatial Downscaling**: Thu nhỏ ảnh camera xuống 0.5x trước khi phát hiện khuôn mặt để giảm tải CPU 4 lần.
    *   **Throttling QR Code**: Giới hạn tần suất quét QR xuống 6 lần/giây thay vì quét liên tục trên mọi khung hình.
    *   **Native Memory Management**: Sử dụng cơ chế dọn dẹp chủ động đối với con trỏ C++ của OpenCV (`Mat`, `Rect`), giải quyết triệt để lỗi rò rỉ bộ nhớ (GC Overhead).

---

## ⚙️ Hướng dẫn cài đặt & Cấu hình nhanh

### 1. Cấu hình Database & Kết nối (Supabase / Postgres)
Hệ thống sử dụng file cấu hình động, tách biệt hoàn toàn thông tin nhạy cảm.

1.  Tạo bản sao từ file cấu hình mẫu:
    *   Copy file `src/main/resources/database.properties.example` thành `src/main/resources/database.properties`.
2.  Mở `database.properties` và điền thông tin kết nối Supabase của bạn:
    ```properties
    # Cấu hình kết nối Supabase Cloud
    db.url=jdbc:postgresql://<your-supabase-host>:5432/postgres?sslmode=require
    db.user=postgres.<your-project-id>
    db.password=<your-supabase-password>
    ```

> [!NOTE]  
> Ứng dụng tích hợp tính năng **Schema Auto-Migration**. Khi khởi chạy lần đầu với CSDL mới, hệ thống sẽ tự động khởi tạo các bảng `userdetails` (kèm cột vector `face_embedding`) và `userattendance` mà bạn không cần chạy lệnh SQL thủ công.

---

### 2. Luồng đăng ký khuôn mặt (Enrollment)
1.  Khởi chạy ứng dụng và đăng nhập (Tài khoản mặc định: `admin` | Mật khẩu: `123`).
2.  Truy cập vào giao diện **Enrollment**. Nhập ID người dùng (ID này phải tồn tại trong bảng `userdetails`).
3.  Nhấp nút **Start Capture** và giữ khuôn mặt trước camera. 
4.  Hệ thống sẽ chụp **15 ảnh mẫu** cực nhanh (~0.5 giây), tự động trích xuất các vector đặc trưng SFace, tính trung bình và chuẩn hóa L2, sau đó cập nhật trực tiếp lên Supabase.

---

### 3. Hướng dẫn chạy và đóng gói ứng dụng

*   **Chạy ứng dụng dưới chế độ phát triển (Development)**:
    ```bash
    mvn clean javafx:run
    ```
*   **Đóng gói ứng dụng thành file Runnable JAR**:
    ```bash
    mvn clean package
    ```
    *(File `.jar` sau khi build xong sẽ nằm trong thư mục `target/`)*.

---

## 🔒 Bảo mật thông tin (GitIgnore)
Các file nhạy cảm và dữ liệu cá nhân đã được cấu hình loại trừ trong `.gitignore`:
*   `src/main/resources/database.properties` (Mật khẩu CSDL Cloud)
*   `dataset/` (Ảnh chụp khuôn mặt gốc của người dùng)
*   `model.yml` / các tệp tin lưu trữ nhị phân cục bộ.
