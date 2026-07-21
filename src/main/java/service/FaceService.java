package service;

import org.bytedeco.javacpp.indexer.FloatIndexer;
import org.bytedeco.opencv.opencv_core.*;
import org.bytedeco.opencv.opencv_objdetect.CascadeClassifier;
import org.bytedeco.opencv.opencv_objdetect.FaceRecognizerSF;
import dao.ConnectionProvider;

import java.io.File;
import java.io.FilenameFilter;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.bytedeco.opencv.global.opencv_core.CV_32F;
import static org.bytedeco.opencv.global.opencv_imgcodecs.imread;
import static org.bytedeco.opencv.global.opencv_imgproc.resize;

public class FaceService {

    private static FaceService instance;

    private CascadeClassifier faceDetector;
    private FaceRecognizerSF recognizerSF;
    private volatile boolean isModelLoaded = false;
    private final String modelPath = "face_recognition_sface_2021dec.onnx";

    public static class FaceRect {
        public final int x, y, width, height;

        public FaceRect(int x, int y, int width, int height) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }
    }

    public static class PredictionResult {
        public final int label;
        public final double confidence;

        public PredictionResult(int label, double confidence) {
            this.label = label;
            this.confidence = confidence;
        }
    }

    public static class UserEmbedding {
        public final int id;
        public final String name;
        public final String email;
        public final Mat embedding;

        public UserEmbedding(int id, String name, String email, Mat embedding) {
            this.id = id;
            this.name = name;
            this.email = email;
            this.embedding = embedding;
        }
    }

    private final List<UserEmbedding> userCache = new CopyOnWriteArrayList<>();

    private FaceService() {
        initDetector();
        downloadModelIfNeeded();
        loadModel();
        
        // Tải cache đặc trưng khuôn mặt bất đồng bộ từ CSDL để tránh block UI Thread khi khởi động
        Thread cacheThread = new Thread(this::loadUserCache);
        cacheThread.setName("FaceService-CacheLoader");
        cacheThread.setDaemon(true);
        cacheThread.start();
    }

    public static synchronized FaceService getInstance() {
        if (instance == null) {
            instance = new FaceService();
        }
        return instance;
    }

    private void initDetector() {
        try {
            URL cascadeResource = getClass().getResource("/haarcascade_frontalface_default.xml");
            if (cascadeResource != null) {
                String path = new File(cascadeResource.toURI()).getAbsolutePath();
                faceDetector = new CascadeClassifier(path);
                System.out.println("Tải Haar Cascade thành công từ: " + path);
            } else {
                System.err.println("Không tìm thấy file haarcascade_frontalface_default.xml trong resources.");
            }
        } catch (Exception e) {
            System.err.println("Lỗi khởi tạo Haar Cascade detector:");
            e.printStackTrace();
        }
    }

    private void downloadModelIfNeeded() {
        File file = new File(modelPath);
        if (!file.exists()) {
            String modelUrl = "https://github.com/opencv/opencv_zoo/raw/main/models/face_recognition_sface/face_recognition_sface_2021dec.onnx";
            System.out.println("Tải mô hình SFace từ " + modelUrl + "...");
            try (InputStream in = new URL(modelUrl).openStream()) {
                Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                System.out.println("Tải mô hình SFace thành công!");
            } catch (Exception e) {
                System.err.println("Lỗi khi tải tự động mô hình SFace: " + e.getMessage());
                e.printStackTrace();
            }
        }
    }

    public synchronized boolean loadModel() {
        try {
            File file = new File(modelPath);
            if (file.exists()) {
                if (recognizerSF != null) {
                    recognizerSF.close();
                }
                recognizerSF = FaceRecognizerSF.create(file.getAbsolutePath(), "");
                isModelLoaded = true;
                System.out.println("Tải mô hình SFace thành công từ: " + file.getAbsolutePath());
                return true;
            } else {
                System.err.println("Không tìm thấy file mô hình SFace '" + modelPath + "'.");
                isModelLoaded = false;
                return false;
            }
        } catch (Exception e) {
            System.err.println("Lỗi khi nạp mô hình SFace:");
            e.printStackTrace();
            isModelLoaded = false;
            return false;
        }
    }

    public synchronized void loadUserCache() {
        // Giải phóng các đối tượng Mat cũ trong bộ đệm để tránh rò rỉ bộ nhớ native
        for (UserEmbedding ue : userCache) {
            if (ue.embedding != null) {
                ue.embedding.close();
            }
        }
        userCache.clear();

        // Đảm bảo cột face_embedding tồn tại trong CSDL
        try (Connection conn = ConnectionProvider.getCon();
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("ALTER TABLE userdetails ADD COLUMN IF NOT EXISTS face_embedding REAL[]");
        } catch (Exception e) {
            System.err.println("Không thể cập nhật cấu trúc bảng CSDL (userdetails): " + e.getMessage());
        }

        String sql = "SELECT id, name, email, face_embedding FROM userdetails WHERE face_embedding IS NOT NULL";
        try (Connection conn = ConnectionProvider.getCon();
             PreparedStatement stmt = conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {

            while (rs.next()) {
                int id = rs.getInt("id");
                String name = rs.getString("name");
                String email = rs.getString("email");
                
                Array arr = rs.getArray("face_embedding");
                if (arr != null) {
                    Object arrayObj = arr.getArray();
                    float[] floatArray = new float[128];
                    if (arrayObj instanceof Float[]) {
                        Float[] boxedArray = (Float[]) arrayObj;
                        for (int i = 0; i < boxedArray.length && i < 128; i++) {
                            floatArray[i] = boxedArray[i] == null ? 0f : boxedArray[i];
                        }
                    } else if (arrayObj instanceof Double[]) {
                        Double[] boxedArray = (Double[]) arrayObj;
                        for (int i = 0; i < boxedArray.length && i < 128; i++) {
                            floatArray[i] = boxedArray[i] == null ? 0f : boxedArray[i].floatValue();
                        }
                    } else if (arrayObj instanceof float[]) {
                        System.arraycopy((float[]) arrayObj, 0, floatArray, 0, Math.min(((float[]) arrayObj).length, 128));
                    } else if (arrayObj instanceof double[]) {
                        double[] src = (double[]) arrayObj;
                        for (int i = 0; i < src.length && i < 128; i++) {
                            floatArray[i] = (float) src[i];
                        }
                    } else if (arrayObj instanceof Object[]) {
                        Object[] src = (Object[]) arrayObj;
                        for (int i = 0; i < src.length && i < 128; i++) {
                            if (src[i] instanceof Number) {
                                floatArray[i] = ((Number) src[i]).floatValue();
                            }
                        }
                    }

                    Mat embMat = new Mat(1, 128, CV_32F);
                    FloatIndexer indexer = embMat.createIndexer();
                    for (int i = 0; i < floatArray.length && i < 128; i++) {
                        indexer.put(0, i, floatArray[i]);
                    }

                    userCache.add(new UserEmbedding(id, name, email, embMat));
                }
            }
            System.out.println("Đã tải thành công " + userCache.size() + " embeddings người dùng từ CSDL vào bộ nhớ!");
        } catch (Exception e) {
            System.err.println("Lỗi khi tải cache embeddings từ CSDL:");
            e.printStackTrace();
        }
    }

    public synchronized int getUserCacheSize() {
        return userCache.size();
    }

    public boolean isModelLoaded() {
        return isModelLoaded;
    }

    /**
     * Phát hiện khuôn mặt trong ảnh xám. Sử dụng kỹ thuật downscaling (spatial quantization) để tăng tốc độ.
     */
    public synchronized List<FaceRect> detectFaces(Mat grayImage, double scale) {
        if (faceDetector == null || grayImage == null || grayImage.empty()) {
            return Collections.emptyList();
        }

        List<FaceRect> facesList = new ArrayList<>();

        if (scale >= 1.0) {
            try (RectVector faces = new RectVector()) {
                faceDetector.detectMultiScale(grayImage, faces, 1.15, 5, 0, new Size(30, 30), new Size(0, 0));
                for (int i = 0; i < faces.size(); i++) {
                    try (Rect rect = faces.get(i)) {
                        facesList.add(new FaceRect(rect.x(), rect.y(), rect.width(), rect.height()));
                    }
                }
            }
        } else {
            int scaledW = (int) (grayImage.cols() * scale);
            int scaledH = (int) (grayImage.rows() * scale);
            int minFaceSize = Math.max(10, (int) (30 * scale));
            if (scaledW > minFaceSize && scaledH > minFaceSize) {
                try (Mat smallGray = new Mat();
                     RectVector faces = new RectVector()) {
                    
                    resize(grayImage, smallGray, new Size(scaledW, scaledH));
                    faceDetector.detectMultiScale(smallGray, faces, 1.15, 5, 0, new Size(minFaceSize, minFaceSize), new Size(0, 0));
                    
                    for (int i = 0; i < faces.size(); i++) {
                        try (Rect rect = faces.get(i)) {
                            int x = (int) (rect.x() / scale);
                            int y = (int) (rect.y() / scale);
                            int w = (int) (rect.width() / scale);
                            int h = (int) (rect.height() / scale);

                            x = Math.max(0, x);
                            y = Math.max(0, y);
                            w = Math.min(w, grayImage.cols() - x);
                            h = Math.min(h, grayImage.rows() - y);

                            facesList.add(new FaceRect(x, y, w, h));
                        }
                    }
                }
            }
        }
        return facesList;
    }

    /**
     * Nhận diện khuôn mặt sử dụng trích xuất đặc trưng mạng sâu (SFace) và so khớp Cosine Similarity.
     * @param colorFace112x112 ảnh màu RGB/BGR khuôn mặt đã resize về 112x112
     */
    public synchronized PredictionResult predict(Mat colorFace112x112) {
        if (recognizerSF == null || !isModelLoaded || userCache.isEmpty()) {
            return new PredictionResult(-1, -1.0);
        }

        try (Mat liveFeature = new Mat()) {
            recognizerSF.feature(colorFace112x112, liveFeature);

            int bestUserId = -1;
            double maxSimilarity = -1.0;

            for (UserEmbedding ue : userCache) {
                double similarity = recognizerSF.match(liveFeature, ue.embedding, FaceRecognizerSF.FR_COSINE);
                if (similarity > maxSimilarity) {
                    maxSimilarity = similarity;
                    bestUserId = ue.id;
                }
            }

            return new PredictionResult(bestUserId, maxSimilarity);
        } catch (Exception e) {
            System.err.println("Lỗi khi chạy dự đoán qua SFace DNN: " + e.getMessage());
            e.printStackTrace();
            return new PredictionResult(-1, -1.0);
        }
    }

    /**
     * Trích xuất đặc trưng cho toàn bộ ảnh trong dataset, tính trung bình & chuẩn hóa,
     * sau đó cập nhật trực tiếp vào cơ sở dữ liệu (Supabase/PostgreSQL).
     */
    public synchronized boolean trainModel() {
        System.out.println("Đang tính toán trích xuất đặc trưng ảnh khuôn mặt từ dataset...");
        File datasetDir = new File("dataset");
        FilenameFilter imgFilter = (dir, name) -> name.toLowerCase().endsWith(".jpg");
        File[] imageFiles = datasetDir.listFiles(imgFilter);

        if (imageFiles == null || imageFiles.length == 0) {
            System.err.println("Không tìm thấy ảnh mẫu nào trong thư mục 'dataset'.");
            return false;
        }

        // Gom nhóm ảnh theo User ID
        java.util.Map<Integer, List<File>> userImagesMap = new java.util.HashMap<>();
        for (File imgFile : imageFiles) {
            try {
                String[] parts = imgFile.getName().split("\\.");
                int userId = Integer.parseInt(parts[1]);
                userImagesMap.computeIfAbsent(userId, k -> new ArrayList<>()).add(imgFile);
            } catch (Exception e) {
                // Bỏ qua các file không đúng định dạng tên
            }
        }

        try (Connection conn = ConnectionProvider.getCon()) {
            for (java.util.Map.Entry<Integer, List<File>> entry : userImagesMap.entrySet()) {
                int userId = entry.getKey();
                List<File> files = entry.getValue();

                System.out.println("Trích xuất vector cho User ID: " + userId + " (" + files.size() + " ảnh mẫu)...");

                float[] averageEmbedding = new float[128];
                int validCount = 0;

                for (File file : files) {
                    try (Mat imgColor = imread(file.getAbsolutePath());
                         Mat liveFeature = new Mat()) {

                        if (imgColor.empty()) continue;

                        try (Mat resized = new Mat()) {
                            resize(imgColor, resized, new Size(112, 112));
                            recognizerSF.feature(resized, liveFeature);

                            float[] emb = new float[128];
                            FloatIndexer indexer = liveFeature.createIndexer();
                            for (int i = 0; i < 128; i++) {
                                emb[i] = indexer.get(0, i);
                            }

                            for (int i = 0; i < 128; i++) {
                                averageEmbedding[i] += emb[i];
                            }
                            validCount++;
                        }
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }

                if (validCount > 0) {
                    // Tính trung bình
                    for (int i = 0; i < 128; i++) {
                        averageEmbedding[i] /= validCount;
                    }

                    // Chuẩn hóa L2 norm để so khớp Cosine chính xác hơn
                    double norm = 0.0;
                    for (int i = 0; i < 128; i++) {
                        norm += averageEmbedding[i] * averageEmbedding[i];
                    }
                    norm = Math.sqrt(norm);
                    if (norm > 0) {
                        for (int i = 0; i < 128; i++) {
                            averageEmbedding[i] /= norm;
                        }
                    }

                    // Lưu trực tiếp vào CSDL Supabase
                    String sql = "UPDATE userdetails SET face_embedding = ? WHERE id = ?";
                    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
                        Float[] boxed = new Float[128];
                        for (int i = 0; i < 128; i++) {
                            boxed[i] = averageEmbedding[i];
                        }
                        Array sqlArray = conn.createArrayOf("float4", boxed);
                        stmt.setArray(1, sqlArray);
                        stmt.setInt(2, userId);
                        stmt.executeUpdate();
                    }
                }
            }

            // Tải lại bộ đệm
            loadUserCache();
            System.out.println("Hoàn tất đồng bộ đặc trưng khuôn mặt lên CSDL!");
            return true;
        } catch (Exception e) {
            System.err.println("Lỗi khi cập nhật đặc trưng CSDL: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }
}
