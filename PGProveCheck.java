
import java.lang.management.ManagementFactory;
import java.sql.*;
import java.util.TimeZone;
import java.io.FileWriter;
import java.io.PrintWriter;

public class PGProveCheck {

    private static final String URL =
            "jdbc:postgresql://localhost:5432/demo";

    private static final String USER = "postgres";
    private static final String PASSWORD = "12345";

    private static final String QUERY =
            "SELECT * FROM users";

    private static final int[] FETCH_SIZES = {
            0, 100, 1000, 10000, 50000
    };

    private static final boolean[] AUTO_COMMIT_VALUES = {
            true, false
    };

    private static final int WARMUP_RUNS = 1;
    private static final int MEASURED_RUNS = 3;

    static class Result {
        boolean autoCommit;
        int fetchSize;
        int run;

        long before;
        long afterExecute;
        long afterFullRead;

        long executeTimeMs;
        long totalTimeMs;

        long count;
    }

    // Current used Java heap
    static long usedHBytes() {
        System.gc();

        return ManagementFactory
                .getMemoryMXBean()
                .getHeapMemoryUsage()
                .getUsed();
    }

    static double toMiB(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }

    static Result runBenchmark(
            boolean autoCommit,
            int fetchSize,
            int run
    ) throws SQLException {

        Result result = new Result();

        result.autoCommit = autoCommit;
        result.fetchSize = fetchSize;
        result.run = run;

        try (Connection conn =
                     DriverManager.getConnection(
                             URL, USER, PASSWORD
                     )) {

            conn.setAutoCommit(autoCommit);

            result.before = usedHBytes();

            try (Statement stmt = conn.createStatement()) {

                stmt.setFetchSize(fetchSize);

                long start = System.nanoTime();

                try (ResultSet rs =
                             stmt.executeQuery(QUERY)) {

                    long afterExecuteTime =
                            System.nanoTime();

                    result.afterExecute = usedHBytes();

                    result.executeTimeMs =
                            (afterExecuteTime - start)
                                    / 1_000_000;

                    long count = 0;
                    long checksum = 0;

                    while (rs.next()) {
                        count++;

                        // Read the primary key to ensure
                        // the application consumes row data.
                        checksum += rs.getLong("id");
                    }

                    long afterReadTime =
                            System.nanoTime();

                    result.totalTimeMs =
                            (afterReadTime - start)
                                    / 1_000_000;

                    result.afterFullRead =
                            usedHBytes();

                    result.count = count;

                    // Prevent checksum from being optimized away.
                    if (checksum == -1) {
                        System.out.println(checksum);
                    }
                }
            }

            // End the transaction for cursor-based tests.
            if (!autoCommit) {
                conn.rollback();
            }
        }

        return result;
    }

    static void printResult(Result r) {

        System.out.println(
                "AutoCommit: " + r.autoCommit
        );

        System.out.println(
                "Fetch Size: " + r.fetchSize
        );

        System.out.println(
                "Run: " + r.run
        );

        System.out.printf(
                "Before: %.2f MiB%n",
                toMiB(r.before)
        );

        System.out.printf(
                "After Execute: %.2f MiB%n",
                toMiB(r.afterExecute)
        );

        System.out.printf(
                "After Full Read: %.2f MiB%n",
                toMiB(r.afterFullRead)
        );

        System.out.println(
                "Execute Time: " + r.executeTimeMs + " ms"
        );

        System.out.println(
                "Total Time: " + r.totalTimeMs + " ms"
        );

        System.out.println(
                "Count: " + r.count
        );

        System.out.println("-----------------------------------");
    }

    static void writeCsv(Result[] results)
            throws Exception {

        try (PrintWriter writer =
                     new PrintWriter(
                             new FileWriter("benchmark-results.csv")
                     )) {

            writer.println(
                    "AutoCommit,FetchSize,Run," +
                            "BeforeBytes,AfterExecuteBytes," +
                            "AfterFullReadBytes," +
                            "ExecuteTimeMs,TotalTimeMs,Count"
            );

            for (Result r : results) {

                writer.printf(
                        "%b,%d,%d,%d,%d,%d,%d,%d,%d%n",
                        r.autoCommit,
                        r.fetchSize,
                        r.run,
                        r.before,
                        r.afterExecute,
                        r.afterFullRead,
                        r.executeTimeMs,
                        r.totalTimeMs,
                        r.count
                );
            }
        }

        System.out.println(
                "CSV saved: benchmark-results.csv"
        );
    }

    public static void main(String[] args)
            throws Exception {

        TimeZone.setDefault(
                TimeZone.getTimeZone("Asia/Kolkata")
        );

        Class.forName("org.postgresql.Driver");

        int totalRuns =
                AUTO_COMMIT_VALUES.length *
                        FETCH_SIZES.length *
                        (WARMUP_RUNS + MEASURED_RUNS);

        Result[] results = new Result[
                AUTO_COMMIT_VALUES.length *
                        FETCH_SIZES.length *
                        MEASURED_RUNS
                ];

        int resultIndex = 0;
        int progress = 0;

        System.out.println(
                "======================================"
        );

        System.out.println(
                " PostgreSQL JDBC Fetch Benchmark"
        );

        System.out.println(
                "======================================"
        );

        System.out.println(
                "Total executions: " + totalRuns
        );

        for (boolean autoCommit : AUTO_COMMIT_VALUES) {

            for (int fetchSize : FETCH_SIZES) {

                System.out.println("\n==================================");
                System.out.println(
                        "AutoCommit = " + autoCommit +
                                ", FetchSize = " + fetchSize
                );
                System.out.println("==================================");

                // Warm-up runs
                for (int i = 1; i <= WARMUP_RUNS; i++) {

                    runBenchmark(
                            autoCommit,
                            fetchSize,
                            -i
                    );

                    progress++;

                    System.out.println(
                            "Warm-up completed: " +
                                    progress + "/" + totalRuns
                    );
                }

                // Actual benchmark runs
                for (int i = 1; i <= MEASURED_RUNS; i++) {

                    Result r = runBenchmark(
                            autoCommit,
                            fetchSize,
                            i
                    );

                    if (r.count != 1_000_000) {
                        throw new IllegalStateException(
                                "Expected 1 million rows, got " +
                                        r.count
                        );
                    }

                    results[resultIndex++] = r;

                    printResult(r);

                    progress++;

                    System.out.println(
                            "Progress: " +
                                    progress + "/" + totalRuns
                    );
                }
            }
        }

        writeCsv(results);

        System.out.println("\nBENCHMARK COMPLETED!");
    }
}
