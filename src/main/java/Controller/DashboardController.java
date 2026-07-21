package Controller;

import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;

import java.io.IOException;

public class DashboardController {
    @FXML
    private Button btnRegisterUser;
    @FXML
    private Button btnViewUser;
    @FXML
    private TextArea txtReadme;

    @FXML
    public void initialize() {
        if (txtReadme != null) {
            String quickGuide = 
                "=========================================================================\n" +
                "  🚀 SMART ATTENDANCE CHECK SYSTEM - VERSION 2.0 (AI DEEP LEARNING)\n" +
                "=========================================================================\n\n" +
                "✨ THÔNG TIN NÂNG CẤP PHIÊN BẢN 2.0:\n" +
                "  • Tích hợp mô hình AI Học Sâu SFace (128D Vector Embedding) nhận diện siêu tốc.\n" +
                "  • Đồng bộ dữ liệu khuôn mặt thời gian thực trên Cloud Database (Supabase).\n" +
                "  • Tự động đăng ký khuôn mặt mới mà không cần huấn luyện lại hệ thống.\n" +
                "  • Giao diện chuẩn phong cách Nhật Bản (Zen Enterprise) tối giản & trực quan.\n\n" +
                "-------------------------------------------------------------------------\n" +
                "📖 HƯỚNG DẪN THAO TÁC NHANH DÀNH CHO NGUỜI DÙNG:\n" +
                "-------------------------------------------------------------------------\n" +
                " 1. [Register User]   : Nhập hồ sơ nhân viên mới (Họ tên, Email, Số điện thoại, Ảnh).\n" +
                " 2. [View User]       : Xem danh sách toàn bộ nhân viên, tìm kiếm và xóa tài khoản.\n" +
                " 3. [Update User]     : Tìm kiếm và cập nhật lại thông tin cá nhân của nhân viên.\n" +
                " 4. [Generate QR]     : Tạo mã QR định danh cá nhân cho nhân viên.\n" +
                " 5. [Enroll]          : Bật camera chụp 15 ảnh mẫu để kích hoạt AI cho nhân viên mới.\n" +
                " 6. [Mark Attendance] : Bật camera quét mặt/mã QR tự động điểm danh hàng ngày.\n\n" +
                "-------------------------------------------------------------------------\n" +
                "⚡ Trang thái hệ thống: Database Cloud Connected | AI Engine Active (30 FPS)";

            txtReadme.setText(quickGuide);
        }
    }

    @FXML
    public void handleUserRegister() throws IOException {
        try {
            Parent root = FXMLLoader.load(getClass().getResource("/forms/UserRegistration.fxml"));
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            stage.setTitle("User Registration");
            stage.show();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void handleViewUser() throws IOException {
        try {
            Parent root = FXMLLoader.load(getClass().getResource("/forms/ViewUser.fxml"));
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            stage.setTitle("View User");
            stage.show();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void handleUpdateUser() throws IOException {
        try {
            Parent root = FXMLLoader.load(getClass().getResource("/forms/UserBox.fxml"));
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            stage.setTitle("Find User to Update");
            stage.show();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void handleGenerateQR() throws IOException {
        try {
            Parent root = FXMLLoader.load(getClass().getResource("/forms/GenerateQR.fxml"));
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            stage.setTitle("Generate QR");
            stage.show();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void handleMarkAttendance() throws IOException {
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/forms/MarkAttendance.fxml"));
            Parent root = loader.load();
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            MarkAttendanceController controller = loader.getController();

            stage.setTitle("Mark Attendance");
            stage.show();
            stage.setOnCloseRequest(event -> controller.stopCamera());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void handleEnrollment() throws IOException {
        try {
            FXMLLoader loader = new FXMLLoader(getClass().getResource("/forms/Enrollment.fxml"));
            Parent root = loader.load();
            Stage stage = new Stage();
            stage.setScene(new Scene(root));
            EnrollmentController controller = loader.getController();

            stage.setTitle("Enrollment");
            stage.show();
            stage.setOnCloseRequest(event -> controller.stopCamera());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
