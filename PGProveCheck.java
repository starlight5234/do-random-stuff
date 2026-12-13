import java.lang.management.ManagementFactory;
import java.sql.*;
import java.util.TimeZone;

public class PGProveCheck {

    static long usedHBytes(){
        System.gc();
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }


    static void main() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));

        try {
            Class.forName("org.postgresql.Driver");
        } catch (ClassNotFoundException e){
            System.out.println("Class Not Found");
        }

        long before = usedHBytes();

        try (Connection conn = DriverManager.getConnection("jdbc:postgresql://localhost:5432/demo", "postgres", "12345")
        ){
//             conn.setAutoCommit(false);
            try (Statement stmt = conn.createStatement()) {
                 stmt.setFetchSize(1000);
                try (ResultSet rs = stmt.executeQuery("select * from users")) {
                    long afterExec = usedHBytes();

                    int count = 0;
                    while (rs.next()) {
                        count++;
                    }

                    long afterFullRead = usedHBytes();

                    System.out.println("Before: " + before);
                    System.out.println("After: " + afterExec);
                    System.out.println("After Full Read: " + afterFullRead);
                    System.out.println("Count: " + count);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
