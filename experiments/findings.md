# Experimental methodology and findings

## Common methodology

The four experiments were run using Android's native SQLite bindings on a Pixel 7 emulator (Android API 36). Fresh temporary databases and three trials per configuration were used; trial order was rotated or alternated. The insertion workloads used a synthetic table with an integer primary key, a text title and an integer release year, with prepared statements. FULL synchronization was used; the storage and transaction batching experiments used DELETE journaling. The experimental classes were placed under `androidTest`, separate from production code. The reported measurements were supplied by the team member from actual runs; the companion analysis recalculates summaries from those observations and does not rerun Android tests.

## 1. Transaction performance (12 measurements)

Individual implicit transactions were compared with one explicit transaction containing all inserts, for 1,000 and 10,000 records. Timing includes transaction completion. The recorded mean elapsed times were:

| Records | Individual (ms) | Batched (ms) | Speedup |
|---:|---:|---:|---:|
| 1,000 | 1,890.659 | 8.075 | 234.13x |
| 10,000 | 19,262.560 | 61.249 | 314.50x |

Batching amortizes transaction-level journaling and synchronization overhead across inserts. The measured improvement applies to the tested workload and configuration. Batching also changes the atomicity boundary: the batch commits or rolls back together. This is useful for catalog imports, whereas separate user actions can require independent transactions.

## 2. Journal mode (24 measurements)

DELETE and WAL were compared for individual and batched insertions using FULL synchronization in both modes. Total elapsed time includes insertion, commits, automatic checkpoints if any, and the final explicit WAL checkpoint. The file sizes were measured before that final checkpoint.

| Records | Strategy | DELETE (ms) | WAL (ms) | DELETE/WAL |
|---:|---|---:|---:|---:|
| 1,000 | Individual | 1,625.288 | 442.207 | 3.68x |
| 1,000 | Batched | 6.665 | 7.084 | 0.94x |
| 10,000 | Individual | 17,290.510 | 3,821.996 | 4.52x |
| 10,000 | Batched | 45.976 | 45.423 | 1.01x |

WAL substantially reduced time for individual commits, but there was no consistent advantage for batched inserts. At 10,000 records, the WAL batched case had a 16 KiB main file and a roughly 221.3 KiB WAL before the final checkpoint; these are transient sizes, not final catalog storage. The shared-memory file was not measured. Compare journaling modes within this experiment rather than pooling it with Experiment 1, which was executed separately.

## 3. Concurrency and isolation (18 measurements)

Two independent database handles accessed a single-record table. The first writer changed the value from 0 to 1 and held a transaction open for a target 750 ms. A second connection attempted a read during an exclusive or non-exclusive write, or a competing update. Completion timing was measured relative to the first writer beginning commit.

| Probe | DELETE mean (ms) | WAL mean (ms) | Before-commit completions DELETE/WAL |
|---|---:|---:|---:|
| Exclusive reader | 848.287 | 0.044 | 0/3 vs 3/3 |
| Non-exclusive reader | 0.056 | 0.051 | 3/3 vs 3/3 |
| Competing writer | 852.039 | 850.808 | 0/3 vs 0/3 |

All pre-commit readers saw the old committed value (0). Readers blocked by an exclusive DELETE write saw the new committed value (1). All competing writers completed after the first writer began committing, leaving value 2. WAL improved reader concurrency for the exclusive transaction but did not permit simultaneous writers. A non-exclusive DELETE transaction also allowed reads under this small workload. These outcomes demonstrate isolation in the tested scenarios, not a proof of all ACID guarantees. The roughly 100 ms beyond the target hold may reflect lock-retry and scheduling overhead; the experiment does not isolate its cause.

## 4. Physical storage (27 measurements)

Three page sizes (1, 4 and 16 KiB) were tested at 1,000, 10,000 and 100,000 records. Auto-vacuum was disabled. The upper half of the primary-key range was deleted, then VACUUM rebuilt the database. File size, page count, freelist count and compaction time were recorded.

| Initial rows | Page size | Initial size (KiB) | After deletion (KiB) | After VACUUM (KiB) | Reclaimed (%) |
|---:|---:|---:|---:|---:|---:|
| 1,000 | 1 KiB | 22 | 22 | 12 | 45.45 |
| 1,000 | 4 KiB | 28 | 28 | 20 | 28.57 |
| 1,000 | 16 KiB | 64 | 64 | 32 | 50.00 |
| 10,000 | 1 KiB | 212 | 212 | 106 | 50.00 |
| 10,000 | 4 KiB | 216 | 216 | 112 | 48.15 |
| 10,000 | 16 KiB | 240 | 240 | 144 | 40.00 |
| 100,000 | 1 KiB | 2,271 | 2,271 | 1,124 | 50.51 |
| 100,000 | 4 KiB | 2,252 | 2,252 | 1,112 | 50.62 |
| 100,000 | 16 KiB | 2,256 | 2,256 | 1,136 | 49.65 |

Physical metrics were identical across the three trials in each configuration. Deletion did not shrink any file; freed pages were retained for reuse. After VACUUM all freelists were empty. At 100,000 rows the file-size spread across page sizes was under 1%, while the number of allocated pages fell from 2,271 at 1 KiB to 141 at 16 KiB. Mean VACUUM times at this scale were 15.821, 10.804 and 7.852 ms, respectively. Larger pages may reduce page-management costs, but tree depth, node occupancy and I/O frequency were not directly measured. No general page-size recommendation follows from these timings alone.

## Limitations and implications

The study uses synthetic, narrow records, three trials per configuration, an emulator, and controlled workloads. Physical hardware, real catalog records, larger concurrent workloads and other synchronization settings may behave differently. Power-loss/crash recovery, long-lived read snapshots and direct B-tree height were not tested. The 100,000-row case tests storage, not search latency or per-insert transaction scaling at that size. These are descriptive results; no statistical significance claims are made. Report exact results from the generated tables and use the figures as evidence. The results support batching catalog imports, short write transactions and considering WAL for reader/writer concurrency; they do not require changes to the current app's production configuration.
