
# JDBC Fetch Size vs Default Fetching: Understanding Memory Consumption

This experiment demonstrates one of the most important differences in JDBC: **buffering an entire result set versus fetching rows incrementally from PostgreSQL.**

## 1. Comparing the Results

The following measurements were obtained while fetching 1 million rows from PostgreSQL.

All memory values are shown in MiB (1 MiB = 1,048,576 bytes).

| Measurement | Default Fetching | Fetch Size 1000 |
|---|---:|---:|
| Before Query | 1.76 MiB | 1.76 MiB |
| After Execute | 255.97 MiB | 3.64 MiB |
| After Full Read | 255.98 MiB | 3.42 MiB |
| Rows Read | 1,000,000 | 1,000,000 |

### Key Observation

- Default fetching: approximately 256 MiB.
- Fetch size 1000: approximately 3.64 MiB.
- Difference: approximately 70 times less heap usage at the after-execute measurement.

## 2. Why Does This Happen?

### Scenario A: Default JDBC Fetching

Consider the following code:

```java
ResultSet rs = stmt.executeQuery("SELECT * FROM users");
```

By default, the PostgreSQL JDBC driver uses a fetch size of zero.

This effectively means:

1. Java sends the SQL query to PostgreSQL.
2. PostgreSQL executes the query.
3. PostgreSQL sends the result rows.
4. The JDBC driver retrieves and buffers the entire result set.
5. `executeQuery()` returns the ResultSet.
6. The application starts iterating through the rows.

The important part is step 4.

By the time this line executes:

```java
long afterExec = usedHBytes();
```

The driver has already buffered the million rows.

That's why approximately 256 MiB is consumed immediately after query execution.

### Scenario B: Cursor-Based Fetching

Now consider:

```java
conn.setAutoCommit(false);
stmt.setFetchSize(1000);
```

The behavior changes:

1. Java starts a transaction.
2. Java sends the SQL query.
3. PostgreSQL creates a cursor-backed result retrieval mechanism.
4. JDBC retrieves approximately 1,000 rows at a time.
5. The application processes those rows.
6. JDBC fetches another batch when necessary.

Instead of buffering all one million records, the driver maintains a much smaller working set.

That's why heap consumption stays around 3–4 MiB.

## 3. Why Do We Need `autoCommit=false`?

The PostgreSQL JDBC driver uses server-side cursors for incremental fetching.

These cursors require an active transaction.

When autocommit is enabled, each SQL statement is committed automatically. The driver cannot use the same cursor-based fetching mechanism across multiple fetch operations.

Therefore:

```java
conn.setAutoCommit(false);
```

allows the driver to maintain a transaction while retrieving batches.

Remember to commit or roll back when you're done.

## 4. Why Is Memory After Full Read Almost Unchanged?

Consider the results:

| | After Execute | After Full Read |
|---|---:|---:|
| Default | 268,416,448 bytes | 268,426,576 bytes |
| Fetch Size 1000 | 3,816,272 bytes | 3,583,600 bytes |

In the default case, the data was already buffered before iteration started.

In the cursor-based case, batches are fetched and processed incrementally. Previous batches can become eligible for garbage collection.

This explains why reading all one million records doesn't necessarily increase the final heap measurement.

However, these are memory snapshots, not peak memory measurements.

## 5. Experiment: Compare Different Fetch Sizes

Keep `autoCommit=false` and change only the fetch size.

Try the following configurations:

| Experiment | Fetch Size |
|---|---:|
| 1 | 100 |
| 2 | 1,000 |
| 3 | 10,000 |
| 4 | 50,000 |
| 5 | 0 (default) |

Java configuration:

```java
conn.setAutoCommit(false);
stmt.setFetchSize(1000);
```

Record these three measurements for every experiment:

- Heap after `executeQuery()`.
- Heap after reading all rows.
- Total execution time.

Also, use the same JVM heap configuration for every run.

### What Are We Trying to Understand?

Fetch size introduces a trade-off:

- Smaller fetch size means less client-side buffering but more network round trips.
- Larger fetch size means more client-side buffering but potentially fewer network round trips.

The optimal fetch size depends on the application, network latency, row size and available memory.

## 6. An Important Distinction: Heap Memory vs Total Memory

This experiment measures Java heap memory, not total memory consumption.

Even with `fetchSize=1000`:

- PostgreSQL still executes the query.
- PostgreSQL maintains its own cursor and query state.
- JDBC maintains network and result buffers.
- The JVM uses non-heap memory as well.

Therefore, we should not conclude that the entire database query consumes only 3.6 MiB.

## 7. Final Takeaway

You have demonstrated why fetching a million rows into application memory is often a bad idea.

JDBC fetch size allows you to trade additional network round trips for significantly lower client-side memory consumption.

This is particularly useful when building:

- Large-data exports.
- ETL pipelines.
- Reporting applications.
- Batch-processing systems.
- Data migration utilities.

**The key lesson:**

Fetching one million rows does not necessarily mean storing one million rows in Java heap memory simultaneously.

With appropriate JDBC fetch configuration, applications can process large result sets incrementally and maintain a much smaller memory footprint.
