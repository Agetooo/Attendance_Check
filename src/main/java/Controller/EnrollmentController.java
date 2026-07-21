package Controller;

import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import org.bytedeco.javacv.*;
import org.bytedeco.opencv.opencv_core.*;
import javafx.concurrent.Task;
import java.awt.image.BufferedImage;
import java.io.File;
import java.net.URL;
import java.util.ResourceBundle;

import static org.bytedeco.opencv.global.opencv_imgcodecs.imwrite;
import static org.bytedeco.opencv.global.opencv_imgproc.*;

import service.FaceService;
import java.util.List;

public class EnrollmentController implements Initializable {

    @FXML
    private ImageView camView;
    @FXML
    private TextField tfUserId;
    @FXML
    private Button btnCapture;
    @FXML
    private Label lbCount;

    private OpenCVFrameGrabber grabber;
    private volatile boolean stopThread = false;
    private boolean isCapturing = false;
    private int captureCount = 0;
    private int userId = 0;
    private final int MAX_SAMPLES = 15;

    private final OpenCVFrameConverter.ToMat matConverter = new OpenCVFrameConverter.ToMat();
    private final Java2DFrameConverter java2DConverter = new Java2DFrameConverter();

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        File datasetDir = new File("dataset");
        if (!datasetDir.exists()) {
            datasetDir.mkdirs();
        }
        FaceService.getInstance();
        startCamera();
    }

    private void startCamera() {
        stopThread = false;
        new Thread(() -> {
            try {
                grabber = new OpenCVFrameGrabber(0);
                grabber.start();

                FaceService faceService = FaceService.getInstance();
                Scalar greenColor = new Scalar(0, 255, 0, 1);
                JavaFXFrameConverter fxConverter = new JavaFXFrameConverter();

                while (!stopThread) {
                    Frame frame = grabber.grab();
                    if (frame == null) {
                        Thread.sleep(33);
                        continue;
                    }

                    Mat colorImage = matConverter.convert(frame);
                    if (colorImage != null && !colorImage.empty()) {
                        try (Mat grayImage = new Mat()) {
                            cvtColor(colorImage, grayImage, COLOR_BGR2GRAY);

                            // Phát hiện khuôn mặt bằng Haar Cascade (tối ưu hóa scale = 0.75)
                            List<FaceService.FaceRect> faces = faceService.detectFaces(grayImage, 0.75);

                            for (FaceService.FaceRect faceRect : faces) {
                                try (Rect rect = new Rect(faceRect.x, faceRect.y, faceRect.width, faceRect.height)) {
                                    rectangle(colorImage, rect, greenColor, 3, LINE_8, 0);

                                    if (isCapturing && captureCount < MAX_SAMPLES) {
                                        // SFace huấn luyện trên ảnh màu BGR kích thước 112x112
                                        try (Mat faceToSave = new Mat(colorImage, rect);
                                             Mat resizedFace = new Mat()) {
                                            resize(faceToSave, resizedFace, new Size(112, 112));
                                            String savePath = "dataset/user." + userId + "." + captureCount + ".jpg";
                                            imwrite(savePath, resizedFace);

                                            captureCount++;
                                            final int currentCount = captureCount;
                                            Platform.runLater(() -> lbCount.setText("Số ảnh đã chụp: " + currentCount));
                                        }
                                    }
                                }
                            }

                            if (captureCount >= MAX_SAMPLES) {
                                isCapturing = false;

                                Platform.runLater(() -> {
                                    lbCount.setText("Đã chụp xong! Đang trích xuất đặc trưng...");
                                    btnCapture.setDisable(true);
                                    btnCapture.setText("Đang trích xuất...");
                                });

                                Task<Boolean> trainingTask = new Task<>() {
                                    @Override
                                    protected Boolean call() throws Exception {
                                        return faceService.trainModel();
                                    }
                                };

                                trainingTask.setOnSucceeded(e -> {
                                    boolean success = trainingTask.getValue();
                                    if (success) {
                                        lbCount.setText("Đã lưu đặc trưng khuôn mặt! Sẵn sàng.");
                                    } else {
                                        lbCount.setText("Lỗi khi trích xuất đặc trưng.");
                                    }
                                    btnCapture.setDisable(false);
                                    btnCapture.setText("Bắt đầu Chụp (Giữ 15 ảnh)");
                                });

                                trainingTask.setOnFailed(e -> {
                                    lbCount.setText("Lỗi hệ thống khi trích xuất đặc trưng.");
                                    btnCapture.setDisable(false);
                                    btnCapture.setText("Bắt đầu Chụp (Giữ 15 ảnh)");
                                });

                                new Thread(trainingTask).start();

                                captureCount = 0;
                            }

                            Image fxImage = fxConverter.convert(frame);
                            if (fxImage != null) {
                                Platform.runLater(() -> camView.setImage(fxImage));
                            }
                        }
                    }
                    Thread.sleep(33);
                }

                greenColor.close();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                stopCamera();
            }
        }).start();
    }

    @FXML
    private void handleCaptureButton() {
        String idText = tfUserId.getText();
        if (idText.isEmpty() || !idText.matches("\\d+")) {
            System.err.println("Vui lòng nhập ID hợp lệ (chỉ số).");
            return;
        }

        this.userId = Integer.parseInt(idText);
        this.isCapturing = true;
        this.captureCount = 0;
        btnCapture.setDisable(true);
        btnCapture.setText("Capturing...");
    }

    private Image matToImage(Mat mat) {
        Frame frame = matConverter.convert(mat);
        BufferedImage bufferedImage = java2DConverter.convert(frame);
        return SwingFXUtils.toFXImage(bufferedImage, null);
    }

    public void stopCamera() {
        stopThread = true;
        if (grabber != null) {
            try {
                grabber.stop();
                grabber.release();
            } catch (FrameGrabber.Exception e) {
                e.printStackTrace();
            }
        }
        grabber = null;
    }
}