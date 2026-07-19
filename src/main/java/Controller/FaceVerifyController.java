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

        // 1. Thread xử lý khuôn mặt (Consumer)
        new Thread(() -> {
            int verificationAttempts = 0;
            FaceService faceService = FaceService.getInstance();

            while (isCameraActive) {
                Mat colorImage = nextFrameToProcess.getAndSet(null);
                if (colorImage == null) {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    continue;
                }

                try (Mat matToProcess = colorImage;
                     Mat grayImage = new Mat()) {
                    
                    cvtColor(matToProcess, grayImage, COLOR_BGR2GRAY);

                    // Sử dụng scale = 0.5 (thu nhỏ 2 lần) để tăng tốc độ phát hiện lên ~4 lần
                    List<FaceService.FaceRect> faces = faceService.detectFaces(grayImage, 0.5);

                    boolean foundMatchInFrame = false;
                    boolean foundWrongPersonInFrame = false;

                    for (FaceService.FaceRect faceRect : faces) {
                        // Cắt khuôn mặt từ ảnh màu BGR gốc để đảm bảo trích xuất đặc trưng chính xác
                        try (Rect rect = new Rect(faceRect.x, faceRect.y, faceRect.width, faceRect.height);
                             Mat faceToRecognize = new Mat(matToProcess, rect);
                             Mat resizedFace = new Mat()) {
                            
                            resize(faceToRecognize, resizedFace, new Size(112, 112));

                            FaceService.PredictionResult result = faceService.predict(resizedFace);
                            int predictedId = result.label;
                            double conf = result.confidence;

                            if (predictedId == this.userId && conf >= 0.36) {
                                isCameraActive = false;
                                foundMatchInFrame = true;
                                Platform.runLater(() -> lbStatus.setText("Successfully"));
                                handleAttendance();
                                Thread.sleep(1000); // Giảm thời gian chờ xuống 1s để trải nghiệm mượt mà
                                Platform.runLater(this::closeWindow);
                                break;
                            } else if (predictedId != this.userId && conf >= 0.36) {
                                foundWrongPersonInFrame = true;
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
                    } else {
                        Platform.runLater(() -> lbStatus.setText("Recognizing"));
                    }

                    if (verificationAttempts > 5) {
                        isCameraActive = false;
                        Platform.runLater(() -> DialogUtil.showError("Error", "Failed"));
                        Thread.sleep(1000);
                        Platform.runLater(this::closeWindow);
                        break;
                    }

                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }).start();

        // 2. Thread lấy khung hình từ Camera (Producer)
        new Thread(() -> {
            try {
                grabber = new OpenCVFrameGrabber(0);
                grabber.start();

                while (isCameraActive) {
                    Frame frame = grabber.grab();
                    if (frame == null) break;

                    // Cập nhật giao diện camera lập tức ở UI thread -> mượt 30fps
                    Platform.runLater(() -> {
                        camView.setImage(fxConverter.convert(frame));
                    });

                    // Chuyển và nhân bản khung hình gửi sang Consumer thread
                    try (Mat colorImage = converterToMat.convert(frame)) {
                        if (colorImage != null && !colorImage.empty()) {
                            Mat newFrame = colorImage.clone();
                            Mat oldFrame = nextFrameToProcess.getAndSet(newFrame);
                            if (oldFrame != null) {
                                oldFrame.close(); // Đóng frame cũ chưa kịp xử lý để chống rò rỉ bộ nhớ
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
                Mat skipped = nextFrameToProcess.getAndSet(null);
                if (skipped != null) {
                    skipped.close();
                }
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