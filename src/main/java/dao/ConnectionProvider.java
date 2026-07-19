package dao;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

public class ConnectionProvider {
    private static final HikariDataSource dataSource;

    static {
        Properties props = new Properties();
        String dbUrl = "jdbc:postgresql://localhost:5432/detention?sslmode=disable";
        String dbUser = "postgres";
        String dbPass = "123456";

        try (InputStream input = ConnectionProvider.class.getResourceAsStream("/database.properties")) {
            if (input != null) {
                props.load(input);
                dbUrl = props.getProperty("db.url", dbUrl);
                dbUser = props.getProperty("db.user", dbUser);
                dbPass = props.getProperty("db.password", dbPass);
                System.out.println("Đã tải cấu hình CSDL từ database.properties!");
            } else {
                System.out.println("Không tìm thấy database.properties, sử dụng cấu hình mặc định (Local).");
            }
        } catch (Exception e) {
            System.err.println("Lỗi khi đọc file database.properties: " + e.getMessage());
        }

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(dbUrl);
        config.setUsername(dbUser);
        config.setPassword(dbPass);
        config.setDriverClassName("org.postgresql.Driver");
        
        // Cấu hình tối ưu hóa Connection Pool
        config.setMaximumPoolSize(10);
        config.setMinimumIdle(2);
        config.setIdleTimeout(30000); // 30s idle
        config.setConnectionTimeout(10000); // Tăng lên 10s cho kết nối Cloud như Supabase
        
        // Cache prepared statements để tối ưu hóa hiệu suất truy vấn
        config.addDataSourceProperty("cachePrepStmts", "true");
        config.addDataSourceProperty("prepStmtCacheSize", "250");
        config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");

        dataSource = new HikariDataSource(config);
    }

    public static Connection getCon() {
        try {
            return dataSource.getConnection();
        } catch (SQLException ex) {
            System.err.println("Lỗi nghiêm trọng khi kết nối CSDL qua Connection Pool!");
            ex.printStackTrace();
            return null;
        }
    }

    public static void shutdown() {
        if (dataSource != null) {
            dataSource.close();
        }
    }
}