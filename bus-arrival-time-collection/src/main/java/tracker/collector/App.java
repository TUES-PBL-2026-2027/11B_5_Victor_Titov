package tracker.collector;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class App {

    public static void main(String[] args) throws Exception {
        String url = env("DB_URL", "jdbc:postgresql://localhost:5432/transport");
        String user = env("DB_USER", "transport");
        String password = env("DB_PASSWORD", "transport");

        try (Connection conn = connectWithRetry(url, user, password, 10);
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT version()")) {
            rs.next();
            System.out.println("Connected to: " + rs.getString(1));
        }
    }

    private static Connection connectWithRetry(String url, String user, String password, int attempts)
            throws SQLException, InterruptedException {
        for (int i = 1; ; i++) {
            try {
                return DriverManager.getConnection(url, user, password);
            } catch (SQLException e) {
                if (i >= attempts) throw e;
                System.err.printf("DB not ready (attempt %d/%d): %s%n", i, attempts, e.getMessage());
                Thread.sleep(2000);
            }
        }
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return (v == null || v.isBlank()) ? fallback : v;
    }
}
