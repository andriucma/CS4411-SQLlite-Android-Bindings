"""Validate the Android benchmarks and regenerate the publication figures."""

from argparse import ArgumentParser
from pathlib import Path
from itertools import product
import numpy as np
import pandas as pd

from publication import REPORT, render_all, write_figure_snippets

ROOT = Path(__file__).resolve().parents[1]
RESULTS = ROOT / 'results'
TABLES = ROOT / 'analysis' / 'tables'
parser = ArgumentParser(description=__doc__)
parser.add_argument(
    "--write-tables", action="store_true", help="also write the CSV and LaTeX summary tables"
)
args = parser.parse_args()


def load(name, keys, values):
    df = pd.read_csv(RESULTS / (name + '_performance.csv'))
    expected = set(product(*values))
    actual = set(df[keys].itertuples(index=False, name=None))
    assert actual == expected and len(df) == len(expected), name
    return df


sizes = [1000, 10000]
trials = [1, 2, 3]
modes = ['DELETE', 'WAL']
strategies = ['INDIVIDUAL', 'BATCHED']
scenarios = ['EXCLUSIVE_READER', 'NON_EXCLUSIVE_READER', 'COMPETING_WRITER']
pages = [1024, 4096, 16384]
t = load('transaction', ['rows', 'trial', 'mode'], [sizes, trials, strategies])
j = load(
    'journaling', ['rows', 'trial', 'journal_mode', 'strategy'], [sizes, trials, modes, strategies]
)
c = load('concurrency', ['trial', 'journal_mode', 'scenario'], [trials, modes, scenarios])
s = load('storage', ['rows', 'trial', 'page_size'], [sizes + [100000], trials, pages])
assert np.allclose(j.insert_ms + j.checkpoint_ms, j.total_ms, atol=0.0011, rtol=0)
assert (j.loc[j.journal_mode == 'DELETE', ['checkpoint_ms', 'wal_bytes']] == 0).all().all()
for phase in ['populated', 'deleted', 'vacuumed']:
    assert (s[phase + '_bytes'] == s[phase + '_pages'] * s.page_size).all()
    assert (s[phase + '_freelist'] <= s[phase + '_pages']).all()
assert (s.populated_bytes == s.deleted_bytes).all()
assert (s.vacuumed_freelist == 0).all()
assert (s.reclaimed_bytes == s.deleted_bytes - s.vacuumed_bytes).all()
assert np.allclose(s.bytes_per_row, s.populated_bytes / s.rows, atol=0.0005, rtol=0)
assert (c.outcome == 'SUCCESS').all()
readers = c[c.scenario != 'COMPETING_WRITER']
assert (readers.final_value == 1).all()
assert (readers.loc[readers.completed_before_commit, 'observed_value'] == 0).all()
assert (readers.loc[~readers.completed_before_commit, 'observed_value'] == 1).all()
writers = c[c.scenario == 'COMPETING_WRITER']
assert (~writers.completed_before_commit).all() and (writers.final_value == 2).all()
assert (writers.observed_value == 2).all()


def summary(df, keys, col):
    return (
        df.groupby(keys)[col]
        .agg(n='count', mean_ms='mean', sd_ms='std', min_ms='min', max_ms='max')
        .reset_index()
    )


def write(df, name):
    df.to_csv(TABLES / (name + '.csv'), index=False, float_format='%.6f')


T = summary(t, ['rows', 'mode'], 'elapsed_ms')
T['throughput_rows_s'] = T.rows * 1000 / T.mean_ms
J = summary(j, ['rows', 'journal_mode', 'strategy'], 'total_ms')
J['throughput_rows_s'] = J.rows * 1000 / J.mean_ms
J = J.merge(
    j.groupby(['rows', 'journal_mode', 'strategy'])
    .agg(
        mean_insert_ms=('insert_ms', 'mean'),
        mean_checkpoint_ms=('checkpoint_ms', 'mean'),
        database_bytes=('database_bytes', 'mean'),
        wal_bytes=('wal_bytes', 'mean'),
    )
    .reset_index()
)
C = summary(c, ['scenario', 'journal_mode'], 'elapsed_ms').merge(
    c.groupby(['scenario', 'journal_mode'])
    .agg(
        completed_before_commit=('completed_before_commit', 'sum'),
        observed_value=('observed_value', 'first'),
        final_value=('final_value', 'first'),
    )
    .reset_index()
)
S = summary(s, ['rows', 'page_size'], 'vacuum_ms')
physical = [x for x in s.columns if x not in ['rows', 'page_size', 'trial', 'vacuum_ms']]
assert (s.groupby(['rows', 'page_size'])[physical].nunique() == 1).all().all()
S = S.merge(s.groupby(['rows', 'page_size'])[physical].first().reset_index())
S['bytes_per_row'] = S.populated_bytes / S.rows
S['reclaimed_pct'] = 100 * S.reclaimed_bytes / S.deleted_bytes
S['freelist_pct_after_delete'] = 100 * S.deleted_freelist / S.deleted_pages
A = T.pivot(index='rows', columns='mode', values='mean_ms').reset_index()
A['speedup'] = A.INDIVIDUAL / A.BATCHED
A['reduction_pct'] = 100 * (1 - A.BATCHED / A.INDIVIDUAL)
B = J.pivot(index=['rows', 'strategy'], columns='journal_mode', values='mean_ms').reset_index()
B['speedup'] = B.DELETE / B.WAL
B['reduction_pct'] = 100 * (1 - B.WAL / B.DELETE)
if args.write_tables:
    from table_output import write_latex_tables

    TABLES.mkdir(exist_ok=True)
    for table, name in (
        (T, "transaction_summary"),
        (J, "journaling_summary"),
        (C, "concurrency_summary"),
        (S, "storage_summary"),
        (A, "transaction_comparison"),
        (B, "journaling_comparison"),
    ):
        write(table, name)
    write_latex_tables(ROOT, T, J, C, S)

render_all(ROOT, t, j, c, s)
write_figure_snippets(ROOT)
print(
    f"Validated {len(t) + len(j) + len(c) + len(s)} measurements; "
    f"wrote {len(REPORT)} report figures and 9 standalone figures (PDF + PNG)."
)
print(A.to_string(index=False))
print(B.to_string(index=False))
print(C.to_string(index=False))
print(S[["rows", "page_size", "mean_ms", "sd_ms", "reclaimed_pct"]].to_string(index=False))
