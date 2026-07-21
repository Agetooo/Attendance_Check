package Controller;

import dao.ConnectionProvider;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.stage.Stage;
import org.bytedeco.javacpp.DoublePointer;
import org.bytedeco.javacpp.IntPointer;
import org.bytedeco.javacv.*;
import org.bytedeco.opencv.opencv_core.*;
import service.FaceService;
import utility.DialogUtil;

import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URL;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.ResourceBundle;
import java.util.concurrent.atomic.AtomicReference;

import static org.bytedeco.opencv.global.opencv_imgproc.*;

public class FaceVerifyController implements Initializable {

    @FXML
    private ImageView camView;
    @FXML
    private Label lbStatus;

    private OpenCVFrameGrabber grabber;
    private final OpenCVFrameConverter.ToMat converterToMat = new OpenCVFrameConverter.ToMat();
    private volatile boolean isCameraActive = false;
    private boolean isModelLoaded = false;
    private final JavaFXFrameConverter fxConverter = new JavaFXFrameConverter();
    private final AtomicReference<Mat> nextFrameToProcess = new AtomicReference<>(null);

    private int userId;
    private String userName;
    private String userEmail;

    private MarkAttendanceController mainController; // Tham chiếu tới controller chính

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        FaceService faceService = FaceService.getInstance();
        if (faceService.isModelLoaded() || faceService.loadModel()) {
            isModelLoaded = true;
        } else {
            lbStatus.setText("Lỗi: Không thể tải model!");
            isModelLoaded = false;
        }
    }

    public void initData(int id, String name, String email, MarkAttendanceController mainController) {
        this.userId = id;
        this.userName = name;
        this.userEmail = email;
        this.mainController = mainController;

        lbStatus.setText("Xác thực: " + name);
        startFaceCamera();
    }

    private void startFaceCamera() {
        if (!isModelLoaded) {
            Platform.runLater(() -> {
                DialogUtil.showError("Lỗi Model", "Không thể xác thực. Mô hình SFace ONNX bị lỗi hoặc không tồn tại.");
                closeWindow();
            });
            return;
        }
        if (isCameraActive) return;

        isCameraActive = true;

        new Thread(() -> {
            int retries = 5;
            boolean started = false;
            while (retries > 0 && !started && isCameraActive) {
                try {
                    grabber = new OpenCVFrameGrabber(0);
                    grabber.start();
                    started = true;
                    System.out.println("FaceVerifyController: Đã mở thành công camera!");
                } catch (Exception e) {
                    retries--;
                    System.err.println("FaceVerifyController: Chưa mở được camera, thử lại sau 500ms... Lượt thử còn lại: " + retries);
                    if (grabber != null) {
                        try {
                            grabber.release();
                        } catch (Exception ignored) {}
                        grabber = null;
                    }
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }

            if (!started) {
                Platform.runLater(() -> {
                    DialogUtil.showError("Lỗi Camera", "Không thể truy cập camera. Vui lòng kiểm tra xem camera có bị ứng dụng khác sử dụng không.");
                    closeWindow();
                });
                return;
            }

            try {
                FaceService faceService = FaceService.getInstance();
                if (faceService.getUserCacheSize() == 0) {
                    faceService.loadUserCache();
                }
                if (faceService.getUserCacheSize() == 0) {
                    System.err.println("Cảnh báo: Bộ nhớ Embeddings trong CSDL rỗng (0 mẫu). Vui lòng vào màn hình Đăng ký để chụp mẫu khuôn mặt trước!");
                    Platform.runLater(() -> lbStatus.setText("Chưa có dữ liệu khuôn mặt!"));
                }

                JavaFXFrameConverter fxConverter = new JavaFXFrameConverter();
                int verificationAttempts = 0;
                long lastProcessTime = 0;

                while (isCameraActive) {
                    Frame frame = null;
                    try {
                        frame = grabber.grab();
                    } catch (Throwable e) {
                        System.err.println("FaceVerifyController: Chưa sẵn sàng nhận khung hình (" + e.getMessage() + "), đang thử lại...");
                        try {
                            if (grabber != null) {
                                grabber.release();
                            }
                        } catch (Exception ignored) {}
                        grabber = null;
                        Thread.sleep(300);
                        try {
                            grabber = new OpenCVFrameGrabber(0);
                            grabber.start();
                        } catch (Exception ignored) {}
                        continue;
                    }

                    if (frame == null) {
                        Thread.sleep(33);
                        continue;
                    }

                    // Cập nhật giao diện camera lập tức ở UI thread -> mượt 30fps
                    Image fxImage = fxConverter.convert(frame);
                    if (fxImage != null) {
                        Platform.runLater(() -> camView.setImage(fxImage));
                    }

                    // Tần suất nhận diện khuôn mặt: cứ 250ms xử lý 1 lần để giảm tải CPU/lag
                    long currentTime = System.currentTimeMillis();
                    if (currentTime - lastProcessTime > 250) {
                        lastProcessTime = currentTime;

                        Mat colorImage = converterToMat.convert(frame);
                        if (colorImage != null && !colorImage.empty()) {
                            try (Mat grayImage = new Mat()) {
                                cvtColor(colorImage, grayImage, COLOR_BGR2GRAY);

                                // Sử dụng scale = 0.5 (thu nhỏ 2 lần) để tăng tốc độ phát hiện lên ~4 lần
                                List<FaceService.FaceRect> faces = faceService.detectFaces(grayImage, 0.5);

                                boolean foundMatchInFrame = false;
                                boolean foundWrongPersonInFrame = false;

                                for (FaceService.FaceRect faceRect : faces) {
                                    // Cắt khuôn mặt từ ảnh màu BGR gốc để đảm bảo trích xuất đặc trưng chính xác
                                    try (Rect rect = new Rect(faceRect.x, faceRect.y, faceRect.width, faceRect.height);
                                         Mat faceToRecognize = new Mat(colorImage, rect);
                                         Mat resizedFace = new Mat()) {
                                        
                                        resize(faceToRecognize, resizedFace, new Size(112, 112));

                                        FaceService.PredictionResult result = faceService.predict(resizedFace);
                                        int predictedId = result.label;
                                        double conf = result.confidence;

                                        System.out.println("Đang khớp mặt User [" + this.userId + "] | Kết quả khớp: ID=" + predictedId + " | Độ tương đồng: " + String.format("%.2f", conf));

                                        if (predictedId == this.userId && conf >= 0.34) {
                                            isCameraActive = false;
                                            foundMatchInFrame = true;
                                            Platform.runLater(() -> lbStatus.setText("Successfully"));
                                            handleAttendance();
                                            Thread.sleep(1000); // Giảm thời gian chờ xuống 1s để trải nghiệm mượt mà
                                            Platform.runLater(this::closeWindow);
                                            break;
                                        } else if (predictedId != this.userId && conf >= 0.34) {
                                            foundWrongPersonInFrame = true;
                                        } else if (conf > 0) {
                                            final double currentConf = conf;
                                            Platform.runLater(() -> lbStatus.setText(String.format("Recognizing (%.0f%%)", currentConf * 100)));
                                        }
                                    }
                                }

                                if (foundMatchInFrame) {
                                    break;
                                }

                                if (foundWrongPersonInFrame) {
                                    verificationAttempts++;
                                    final int currentAttempts = verificationAttempts;
                                    Platform.runLater(() -> lbStatus.setText("Wrong! (" + currentAttempts + "/5)"));
                                } else if (faces.isEmpty()) {
                                    Platform.runLater(() -> lbStatus.setText("Put your face here!"));
                                }

                                if (verificationAttempts > 5) {
                                    isCameraActive = false;
                                    Platform.runLater(() -> DialogUtil.showError("Error", "Failed"));
                                    Thread.sleep(1000);
                                    Platform.runLater(this::closeWindow);
                                    break;
                                }
                            }
                        }
                    }

                    Thread.sleep(33); // Throttling nhẹ ở mức ~30fps để giảm tải CPU
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                stopCameraInternal();
            }
        }).start();
    }


    private void handleAttendance() {
        LocalDate today = LocalDate.now();
        String checkQuery = "SELECT checkin, checkout FROM userattendance WHERE userid = ? AND date = ?";

        try (Connection connection = ConnectionProvider.getCon();
             PreparedStatement checkStmt = connection.prepareStatement(checkQuery)) {

            checkStmt.setInt(1, this.userId);
            checkStmt.setDate(2, java.sql.Date.valueOf(today));

            try (ResultSet rs = checkStmt.executeQuery()) {
                if (!rs.next()) {
                    String insertQuery = "INSERT INTO userattendance (userid, date, checkin) VALUES (?, ?, ?)";
                    try (PreparedStatement insertStmt = connection.prepareStatement(insertQuery)) {
                        insertStmt.setInt(1, this.userId);
                        insertStmt.setDate(2, java.sql.Date.valueOf(today));
                        insertStmt.setTimestamp(3, Timestamp.valueOf(LocalDateTime.now()));
                        insertStmt.executeUpdate();
                    }
                    Platform.runLater(() -> DialogUtil.showNotification("Success", "User " + this.userName +" checked in"));
                } else {
                    Timestamp checkinTime = rs.getTimestamp("checkin");
                    Timestamp checkoutTime = rs.getTimestamp("checkout");

                    if (checkoutTime == null) {
                        LocalDateTime checkoutNow = LocalDateTime.now();
                        LocalDateTime checkinLDT = checkinTime.toLocalDateTime();
                        java.time.Duration duration = java.time.Duration.between(checkinLDT, checkoutNow);
                        long hours = duration.toHours();
                        long minutes = duration.toMinutes() % 60;
                        String workDurationText = hours + " giờ " + minutes + " phút";
                        String updateQuery = "UPDATE userattendance SET checkout = ?, workduration = ? " +
                                "WHERE userid = ? AND date = ?";
                        try (PreparedStatement updateStmt = connection.prepareStatement(updateQuery)) {
                            updateStmt.setTimestamp(1, Timestamp.valueOf(checkoutNow));
                            updateStmt.setString(2, workDurationText);
                            updateStmt.setInt(3, this.userId);
                            updateStmt.setDate(4, java.sql.Date.valueOf(today));
                            updateStmt.executeUpdate();
                        }
                        Platform.runLater(() -> DialogUtil.showNotification("Thành công",
                                "User " + this.userName +" checked out" + "\n Duration: " + workDurationText));
                    } else {
                        Platform.runLater(() -> DialogUtil.showNotification( "Success",
                                "User " + this.userName + " đã chấm công xong hôm nay!"));
                    }
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
            Platform.runLater(() -> DialogUtil.showError("Lỗi CSDL", "Có lỗi xảy ra khi chấm công: " + e.getMessage()));
        }
    }

    private void stopCameraInternal() {
        if (grabber != null) {
            try {
                grabber.stop();
                grabber.release();
            } catch (Exception e) { e.printStackTrace(); }
        }
        grabber = null;
    }

    private void closeWindow() {
        isCameraActive = false;
        Stage stage = (Stage) camView.getScene().getWindow();
        stage.close();
    }
}