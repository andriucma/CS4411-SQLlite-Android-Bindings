# Application optimization and validation — findings

## Motivation and implementation

Experiments 5–7 identified a covering index for top-N retrieval and a reverse composite index for genre-first lookups as promising candidates. The version-3 production schema adds `idx_movies_poster_popularity ON movies(has_poster, popularity DESC, id)` and `idx_movie_genres_reverse ON movie_genres(genre_id, movie_id)`. It creates these during fresh initialization and non-destructive upgrades; the original packaged catalog remains unchanged for controlled experiments. Genre filters use JOINs against the association table, maintaining the requirement that every selected genre matches. No additional title, year or standalone popularity index was adopted. This exact combination was assessed in Experiment 8, rather than assuming the performance of the earlier three-index configuration transfers to it.

## Evaluation

On the 9,825-movie catalog, the mean deterministic top-80 ID query time fell from 1.0964 to 0.0632 ms (17.34× speedup, 94.23% reduction). The plan changed from a table scan and temporary B-tree sort to a covering index search on `has_poster`. For single Action, Action + Thriller, both genres with year, and title + Action + year, mean time fell by 47.21%, 27.78%, 23.25%, and 48.90%, respectively. The recorded plans switch from a movie scan with correlated subqueries to a genre-first covering index lookup followed by primary-key lookups and sorting. Multi-genre queries additionally look up the second membership using the primary key. The representative diagram should use the single-genre Action workload only, not imply that all queries use the exact same plan.

Browsing and title-search means changed little; their plans remained unchanged. The year filter was 7.70% slower on average after optimization, also with an unchanged plan. The observed timing difference cannot confidently be attributed to the new indexes, and the experiment does not establish statistical significance.

The main database file increased from 3,485,696 to 3,964,928 bytes (3.324 to 3.781 MiB): 479,232 bytes or 468 KiB, a 13.75% increase. This excludes APK/posters and does not measure ongoing maintenance cost for the exact two-index configuration. The read-heavy catalog makes this overhead a reasonable trade-off, subject to workload and device differences.

## Functional validation and limitations

The Android run reported 14 tests completed with no failures or skips, including backend regression, fresh database installation, v1 and v2 migration, and a search-equivalence test covering 19 scenarios. The migration tests check catalog records, indexes, foreign keys, integrity, and preservation of seeded v2 user data. The benchmark asserts identical ordered results for both configurations; the raw CSV independently demonstrates result-count consistency only. The before/after comparison uses one pair of warmed databases and repeated timings, not independently replicated builds. It measures SQL execution plus cursor materialization, not end-to-end UI latency. It combines index creation and query rewriting, so it cannot isolate their individual contributions. Manual UI validation remains to be confirmed. No universal optimality or performance guarantee is implied.
