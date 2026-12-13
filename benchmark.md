
# PostgreSQL JDBC Fetch Size Benchmark Analysis

## 1. Introduction

This benchmark investigates how PostgreSQL JDBC handles large result sets and how `autoCommit` and `fetchSize` affect:

- Java heap memory consumption.
- Query execution time.
- Total result-reading time.
- Network round trips.
- Overall JDBC performance.

The experiment uses a PostgreSQL Docker container containing **1 million user records**.

The query used throughout the experiment is:

```sql
SELECT * FROM users;
```

The objective is to identify a fetch-size configuration that provides a good balance between memory consumption and query throughput.

---

## 2. Benchmark Configuration

The following combinations were tested:

| AutoCommit | Fetch Sizes |
|---|---|
| true | 0, 100, 1,000, 10,000, 50,000 |
| false | 0, 100, 1,000, 10,000, 50,000 |

Each combination was executed three times, preceded by one warm-up execution.

This resulted in:

- 10 configurations.
- 1 warm-up execution per configuration.
- 3 measured executions per configuration.
- 30 measured executions in total.
- 1 million rows processed per execution.

### Metrics collected

For every execution, the benchmark collected:

1. Heap memory before query execution.
2. Heap memory immediately after `executeQuery()`.
3. Heap memory after reading all records.
4. Time taken by `executeQuery()`.
5. Total time taken to execute and consume the ResultSet.
6. Total number of rows processed.

---

## 3. Benchmark Results

The following table shows the average results across three measured executions.

Memory values are expressed in MiB.

| AutoCommit | Fetch Size | Heap After Execute | Heap After Full Read | Execute Time | Total Time |
|---|---:|---:|---:|---:|---:|
| true | 0 | 255.91 | 255.91 | 1,141 ms | 1,307 ms |
| true | 100 | 255.96 | 255.96 | 1,116 ms | 1,268 ms |
| true | 1,000 | 256.08 | 256.08 | 1,089 ms | 1,242 ms |
| true | 10,000 | 255.95 | 255.95 | 1,153 ms | 1,304 ms |
| true | 50,000 | 255.91 | 255.91 | 1,059 ms | 1,208 ms |
| false | 0 | 255.91 | 255.91 | 1,065 ms | 1,218 ms |
| false | 100 | 3.52 | 3.50 | 1 ms | 6,873 ms |
| false | 1,000 | 3.74 | 3.50 | 2 ms | 1,550 ms |
| false | 10,000 | 5.99 | 3.50 | 12 ms | 1,055 ms |
| false | 50,000 | 16.11 | 3.50 | 55 ms | 1,085 ms |

All configurations successfully processed exactly 1,000,000 records.

---

## 4. Understanding the Role of AutoCommit

One of the most important observations is that `autoCommit` determines whether PostgreSQL JDBC can use server-side cursors for incremental result retrieval.

### Scenario A: AutoCommit Enabled

```java
conn.setAutoCommit(true);
stmt.setFetchSize(10000);
```

The driver generally retrieves and buffers the entire result set.

Changing the fetch size does not provide the expected incremental fetching behavior.

This is evident from the benchmark:

| Fetch Size | Heap After Execute |
|---:|---:|
| 0 | 255.91 MiB |
| 100 | 255.96 MiB |
| 1,000 | 256.08 MiB |
| 10,000 | 255.95 MiB |
| 50,000 | 255.91 MiB |

Regardless of the configured fetch size, the driver buffers approximately 256 MiB of data.

### Scenario B: AutoCommit Disabled

```java
conn.setAutoCommit(false);
stmt.setFetchSize(10000);
```

The driver can use server-side cursors to retrieve records incrementally.

Instead of buffering the entire million-row result set, it retrieves smaller batches.

This dramatically reduces client-side heap consumption.

| Fetch Size | Heap After Execute |
|---:|---:|
| 100 | 3.52 MiB |
| 1,000 | 3.74 MiB |
| 10,000 | 5.99 MiB |
| 50,000 | 16.11 MiB |

The larger the fetch size, the more rows can be buffered at a time.

This explains why heap consumption increases with fetch size when cursor-based fetching is active.

### Important JDBC Conditions

For PostgreSQL JDBC cursor-based fetching, the relevant conditions generally include:

- AutoCommit must be disabled.
- Fetch size must be greater than zero.
- ResultSet must be forward-only.
- ResultSet must be read-only.

If these conditions are not satisfied, the driver generally falls back to buffering the complete result set.

---

## 5. Understanding the Performance Trade-off

The benchmark reveals an interesting relationship between fetch size, memory consumption and execution time.

Consider the results with AutoCommit disabled:

| Fetch Size | Heap After Execute | Total Time |
|---:|---:|---:|
| 100 | 3.52 MiB | 6,873 ms |
| 1,000 | 3.74 MiB | 1,550 ms |
| 10,000 | 5.99 MiB | 1,055 ms |
| 50,000 | 16.11 MiB | 1,085 ms |

### Fetch Size = 100

The driver retrieves approximately 100 records per batch.

For one million records, this means approximately 10,000 fetch batches.

This results in many more network round trips and significantly increases total execution time.

However, memory consumption remains very low.

### Fetch Size = 1,000

The number of fetch batches decreases to approximately 1,000.

Memory consumption remains low, while performance improves considerably.

### Fetch Size = 10,000

The driver retrieves approximately 10,000 records per batch.

This means approximately 100 fetch batches.

The benchmark shows:

- Heap after execute: approximately 5.99 MiB.
- Total reading time: approximately 1,055 ms.

This was the fastest configuration in the initial benchmark.

### Fetch Size = 50,000

The driver retrieves approximately 50,000 records per batch.

This reduces the number of fetch operations to approximately 20.

However, memory consumption increases to approximately 16.11 MiB.

Interestingly, total execution time is slightly worse than fetch size 10,000.

This suggests that increasing fetch size indefinitely does not necessarily improve performance.

---

## 6. Why Is Execute Time So Small With Cursor-Based Fetching?

Consider the following code:

```java
ResultSet rs = stmt.executeQuery(
    "SELECT * FROM users"
);
```

With cursor-based fetching, `executeQuery()` primarily establishes the query and retrieves the initial batch.

It does not necessarily retrieve all one million records before returning.

The remaining records are retrieved while iterating:

```java
while (rs.next()) {
    count++;
}
```

This explains the benchmark results:

| Fetch Size | Execute Time | Total Time |
|---:|---:|---:|
| 100 | 1 ms | 6,873 ms |
| 1,000 | 2 ms | 1,550 ms |
| 10,000 | 12 ms | 1,055 ms |
| 50,000 | 55 ms | 1,085 ms |

As fetch size increases, more data is retrieved during the initial execution.

However, fewer subsequent fetch operations are required.

**Important:** Execute time alone is not a reliable measure of query performance when cursor-based fetching is enabled.

Total time to consume the entire ResultSet is a more meaningful measurement.

---

## 7. Why Does Fetch Size 0 Behave Differently?

One interesting result is:

```java
conn.setAutoCommit(false);
stmt.setFetchSize(0);
```

Despite disabling autocommit, the driver still buffers the entire result set.

This is expected.

A fetch size of zero indicates that the driver should retrieve the complete result set rather than use incremental cursor fetching.

Therefore, both settings are important:

```java
conn.setAutoCommit(false);
stmt.setFetchSize(10000);
```

Disabling autocommit alone is not sufficient.

---

## 8. Understanding Memory Consumption After Full Read

Consider this result:

| Fetch Size | After Execute | After Full Read |
|---:|---:|---:|
| 1,000 | 3.74 MiB | 3.50 MiB |
| 10,000 | 5.99 MiB | 3.50 MiB |
| 50,000 | 16.11 MiB | 3.50 MiB |

Why does memory decrease after reading all records?

Initially, the JDBC driver has buffered a batch of records.

As the application iterates through the ResultSet, previously consumed records can become eligible for garbage collection.

Once all records have been consumed, temporary objects can be reclaimed.

This explains why the heap measurement after full reading can be lower than the measurement immediately after query execution.

### Important Measurement Limitation

The benchmark uses:

```java
System.gc();

return ManagementFactory
    .getMemoryMXBean()
    .getHeapMemoryUsage()
    .getUsed();
```

There are two limitations:

1. `System.gc()` is only a request. It does not guarantee that garbage collection has completed.
2. `getUsed()` measures current heap occupancy, not peak heap consumption.

Therefore, these measurements should be interpreted as approximate retained heap usage rather than actual peak memory usage.

For accurate peak-memory analysis, Java Flight Recorder or a profiler should be used.

---

## 9. Visualizing the Architecture

### AutoCommit Enabled

The general behavior is:

```text
Java Application
       |
       | SELECT * FROM users
       v
PostgreSQL
       |
       | Returns complete result set
       v
JDBC Driver
       |
       | Buffers approximately 1 million rows
       v
Java Heap
       |
       | Approximately 256 MiB
       v
Application processes records
```

### AutoCommit Disabled + Fetch Size 10,000

The general behavior is:

```text
Java Application
       |
       | Active transaction
       v
PostgreSQL
       |
       | Server-side cursor
       v
JDBC Driver
       |
       | Fetch approximately 10,000 rows
       v
Java Application
       |
       | Process current batch
       v
Next batch retrieved
       |
       | Repeat until all records are consumed
       v
ResultSet completed
```

---

## 10. Initial Benchmark Conclusion

The initial benchmark demonstrates three important principles.

### 1. AutoCommit

Disabling autocommit allows PostgreSQL JDBC to use server-side cursors for incremental fetching.

### 2. Fetch Size

Fetch size controls the approximate number of rows retrieved per batch when cursor-based fetching is active.

### 3. Memory and Throughput Trade-off

Smaller fetch sizes reduce client-side buffering but can introduce additional network round trips.

Larger fetch sizes increase memory consumption but can reduce the number of fetch operations.

The objective is to identify a fetch size that provides the best balance between memory consumption and throughput.

### Current Best Configuration

Based on the initial benchmark:

```java
conn.setAutoCommit(false);
stmt.setFetchSize(10000);
```

Results:

| Metric | Value |
|---|---:|
| Records | 1,000,000 |
| Heap after execute | ~5.99 MiB |
| Heap after full read | ~3.50 MiB |
| Average total time | ~1,055 ms |

This configuration currently provides the best observed balance between memory consumption and execution time.

However, three measured runs are not sufficient to establish a definitive winner.

---

## 11. Next Experiment: Find the Optimal Fetch Size

The next experiment should focus on fetch sizes around the current best result.

Keep:

```java
conn.setAutoCommit(false);
```

Test the following fetch sizes:

| Experiment | Fetch Size |
|---|---:|
| 1 | 2,000 |
| 2 | 3,000 |
| 3 | 5,000 |
| 4 | 8,000 |
| 5 | 10,000 |
| 6 | 12,000 |
| 7 | 15,000 |
| 8 | 20,000 |
| 9 | 30,000 |

For each configuration:

- Run two warm-up executions.
- Run five measured executions.
- Record heap after execute.
- Record heap after full read.
- Record execute time.
- Record total consumption time.
- Verify that exactly one million records were processed.

### What Are We Trying to Discover?

We want to determine:

1. At what point does increasing fetch size stop improving throughput?
2. How much additional heap is consumed when fetch size increases?
3. Which configuration provides the best memory/performance trade-off?
4. Is the performance difference consistent across repeated executions?

The next experiment should also randomize test order where practical to reduce the influence of database caching and system load.

---

## 12. Improving Benchmark Accuracy

The current benchmark is useful for understanding JDBC behavior, but further improvements are needed for rigorous performance analysis.

### A. Use Java Flight Recorder

Capture:

- Peak heap usage.
- Garbage collection frequency.
- Garbage collection pause times.
- Allocation rate.
- Object allocation patterns.

### B. Measure Throughput

Calculate:

```text
Throughput = Total Records / Total Reading Time
```

For example, processing one million rows in approximately 1.055 seconds gives:

```text
1,000,000 / 1.055
= approximately 947,867 rows/second
```

This is an approximate application-level consumption rate, not pure PostgreSQL server throughput.

### C. Repeat Measurements

Three runs are a useful starting point, but more runs provide better statistical confidence.

Use at least five measured executions for the next experiment.

Compare averages and medians rather than relying on one execution.

### D. Keep the Environment Consistent

For meaningful comparisons:

- Use the same JVM heap configuration.
- Use the same PostgreSQL dataset.
- Avoid other heavy applications during testing.
- Keep the SQL query unchanged.
- Keep the JDBC driver version unchanged.
- Account for JVM warm-up.
- Account for database caching.

---

## 13. Final Takeaway

The experiment demonstrates why JDBC fetch size and transaction management matter when processing large database result sets.

Fetching one million records does not necessarily mean keeping one million records in Java heap memory simultaneously.

With PostgreSQL JDBC server-side cursor fetching, records can be retrieved incrementally.

The initial experiment shows that:

- Default fetching consumed approximately 256 MiB of measured heap.
- Cursor-based fetching with a batch size of 1,000 consumed approximately 3.74 MiB.
- Cursor-based fetching with a batch size of 10,000 consumed approximately 5.99 MiB.
- Fetch size 10,000 produced the fastest average total reading time in this experiment.

**The key lesson:**

The optimal JDBC fetch size is not necessarily the smallest or largest possible value. It is the value that provides the best balance between client-side memory consumption, network overhead and overall throughput.

The next benchmark will help identify that balance more precisely.
