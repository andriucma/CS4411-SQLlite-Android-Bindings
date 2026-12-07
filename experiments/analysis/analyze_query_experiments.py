"""Validate and summarize experiments 5 to 7. Run from any directory."""

from argparse import ArgumentParser
from pathlib import Path
from itertools import product
import pandas as pd
import numpy as np

ROOT = Path(__file__).resolve().parents[1]
RESULTS = ROOT / 'results'
OUT = ROOT / 'analysis' / 'tables'
TEX = ROOT / 'report' / 'tables'

parser = ArgumentParser(description=__doc__)
parser.add_argument(
    '--figures',
    action='store_true',
    help='validate the results and regenerate the figures and their LaTeX',
)
args = parser.parse_args()
OUT.mkdir(parents=True, exist_ok=True)
TEX.mkdir(parents=True, exist_ok=True)


def read(name):
    return pd.read_csv(RESULTS / (name + '.csv'), encoding='utf-8-sig')


def check(df, keys, levels):
    expected = set(product(*levels))
    actual = set(df[keys].itertuples(index=False, name=None))
    assert actual == expected and len(df) == len(expected), (
        keys,
        len(df),
        expected - actual,
        actual - expected,
    )
    assert not df.isna().any().any(), keys


def counts(df, groups, expected):
    actual = df.groupby(groups).result_count.agg(['min', 'max'])
    assert (actual['min'] == actual['max']).all()
    assert actual['min'].to_dict() == expected


def stats(df, keys, measure='elapsed_ms'):
    return (
        df.groupby(keys, sort=False)[measure]
        .agg(mean_ms='mean', sd_ms='std', n='size')
        .reset_index()
    )


def save(df, name):
    if args.figures:
        return
    df.to_csv(OUT / (name + '.csv'), index=False, float_format='%.9f')


S = ['BASELINE', 'TITLE', 'YEAR', 'POPULARITY', 'POSTER_POPULARITY', 'ALL_FOUR']
W = ['BROWSE', 'TITLE_STAR', 'YEAR_2010_2019', 'GENRE_ACTION', 'COMBINED', 'TOP_80']
G = ['BASELINE', 'REVERSE']
GW = ['ACTION', 'ACTION_THRILLER', 'ACTION_THRILLER_YEAR']
F = ['EXISTS', 'JOIN', 'IN']
R = [1000, 9825, 100000]
C = ['BASELINE', 'TARGETED', 'ALL_FIVE']
SW = W[1:]
B = [1, 2, 3]
T = [1, 2, 3, 4, 5]
s, sp = read('search_index_performance'), read('search_index_query_plans')
g, gp = read('genre_query_performance'), read('genre_query_plans')
q, c, qp = (
    read('index_scalability_queries'),
    read('index_scalability_costs'),
    read('index_scalability_plans'),
)
check(s, ['configuration', 'workload', 'trial'], [S, W, T])
check(sp, ['configuration', 'workload'], [S, W])
check(g, ['configuration', 'workload', 'formulation', 'trial'], [G, GW, F, T])
check(gp, ['configuration', 'workload', 'formulation'], [G, GW, F])
check(q, ['rows', 'configuration', 'build', 'workload', 'trial'], [R, C, B, SW, B])
check(c, ['rows', 'configuration', 'build'], [R, C, B])
check(qp, ['rows', 'configuration', 'build', 'workload'], [R, C, B, SW])
counts(s, ['workload'], dict(zip(W, [9825, 75, 2573, 2703, 295, 80])))
counts(g, ['workload'], dict(zip(GW, [2703, 1048, 295])))
counts(
    q,
    ['rows', 'workload'],
    {
        (r, w): n
        for r, ns in zip(
            R, [[10, 274, 260, 35, 80], [75, 2573, 2703, 295, 80], [767, 26208, 27488, 3011, 80]]
        )
        for w, n in zip(SW, ns)
    },
)
for d in [s, g, q]:
    assert np.isfinite(d.elapsed_ms).all() and (d.elapsed_ms > 0).all()
assert (c.indexed_bytes - c.baseline_bytes == c.index_overhead_bytes).all()
assert (c.inserted_movies == c.rows // 10).all()
assert (c.index_count == c.configuration.map(dict(zip(C, [0, 3, 5])))).all()
assert (c.final_bytes >= c.indexed_bytes).all()
assert (c.index_creation_ms >= 0).all() and (c.insertion_ms > 0).all()
for col in ['baseline_bytes', 'indexed_bytes', 'final_bytes']:
    assert (c[col] % 4096 == 0).all()
assert c.groupby('rows').baseline_bytes.nunique().eq(1).all()
assert c.groupby('rows').initial_associations.nunique().eq(1).all()
assert c.groupby('rows').inserted_associations.nunique().eq(1).all()
assert c.groupby(['rows', 'configuration']).indexed_bytes.nunique().eq(1).all()
assert qp.groupby(['rows', 'configuration', 'workload']).query_plan.nunique().eq(1).all()
plans = qp.drop_duplicates(['rows', 'configuration', 'workload']).pivot(
    index=['rows', 'workload'], columns='configuration', values='query_plan'
)
assert (plans.TARGETED == plans.ALL_FIVE).all()
# Check the metadata logs.
for f, prefix, expected in [
    (
        'search_index_metadata.txt',
        'SEARCHMETA',
        {'sqlite_version': '3.44.3', 'movies': '9825', 'warmups': '2', 'trials': '5'},
    ),
    (
        'genre_query_metadata.txt',
        'GENREMETA',
        {
            'sqlite_version': '3.44.3',
            'movies': '9825',
            'movie_genres': '26420',
            'warmups': '2',
            'trials': '5',
        },
    ),
    (
        'index_scalability_metadata.txt',
        'SCALEMETA',
        {
            'sqlite_version': '3.44.3',
            'source_movies': '9825',
            'shuffle_seed': '4411',
            'builds': '3',
            'warmups': '2',
            'trials_per_build': '3',
            'id_policy': 'sequential_ids_from_shuffled_source_repeated_cyclically',
        },
    ),
]:
    lines = (RESULTS / f).read_text(encoding='utf-8-sig').splitlines()
    actual = {
        p[1]: p[2] for line in lines if line.strip() for p in [line.split(',', 2)] if p[0] == prefix
    }
    assert actual == expected, (f, actual)

ss = stats(s, ['configuration', 'workload'])
gs = stats(g, ['configuration', 'workload', 'formulation'])
# Nested observations: first average the three timings within each build.
bm = (
    q.groupby(['rows', 'configuration', 'workload', 'build'], sort=False)
    .elapsed_ms.mean()
    .reset_index(name='build_mean_ms')
)
qs = stats(bm, ['rows', 'configuration', 'workload'], 'build_mean_ms').rename(
    columns={'n': 'n_builds'}
)
qs['timings_per_build'] = 3
for df, keys, base in [
    (ss, ['workload'], 'BASELINE'),
    (gs, ['workload', 'formulation'], 'BASELINE'),
    (qs, ['rows', 'workload'], 'BASELINE'),
]:
    baseline = df[df.configuration == base].set_index(keys).mean_ms
    df['speedup_vs_baseline'] = [
        baseline.loc[tuple(row) if len(keys) > 1 else row[0]] / v
        for row, v in zip(df[keys].itertuples(index=False, name=None), df.mean_ms)
    ]
for df, raw, keys in [
    (ss, s, ['configuration', 'workload']),
    (gs, g, ['configuration', 'workload', 'formulation']),
    (qs, q, ['rows', 'configuration', 'workload']),
]:
    df['result_count'] = df.merge(
        raw[keys + ['result_count']].drop_duplicates(), on=keys, how='left', validate='one_to_one'
    ).result_count
for d, name in [
    (ss, 'search_index_summary'),
    (gs, 'genre_query_summary'),
    (bm, 'index_scalability_build_means'),
    (qs, 'index_scalability_query_summary'),
]:
    save(d, name)
cs = (
    c.groupby(['rows', 'configuration'], sort=False)
    .agg(
        index_count=('index_count', 'first'),
        initial_associations=('initial_associations', 'first'),
        baseline_bytes=('baseline_bytes', 'first'),
        indexed_bytes=('indexed_bytes', 'first'),
        index_overhead_bytes=('index_overhead_bytes', 'first'),
        index_creation_mean_ms=('index_creation_ms', 'mean'),
        index_creation_sd_ms=('index_creation_ms', 'std'),
        insertion_mean_ms=('insertion_ms', 'mean'),
        insertion_sd_ms=('insertion_ms', 'std'),
        inserted_movies=('inserted_movies', 'first'),
        inserted_associations=('inserted_associations', 'first'),
        final_mean_bytes=('final_bytes', 'mean'),
        n_builds=('build', 'size'),
    )
    .reset_index()
)
cs['storage_overhead_pct'] = 100 * cs.index_overhead_bytes / cs.baseline_bytes
base = cs[cs.configuration == 'BASELINE'].set_index('rows').insertion_mean_ms
cs['insertion_overhead_pct'] = [
    100 * (x / base.loc[r] - 1) for x, r in zip(cs.insertion_mean_ms, cs.rows)
]
save(cs, 'index_scalability_cost_summary')
# Save the query plans next to the summaries.
for d, name in [
    (sp, 'search_index_plan_summary'),
    (gp, 'genre_query_plan_summary'),
    (plans.reset_index(), 'index_scalability_plan_comparison'),
]:
    save(d, name)

labels = dict(zip(W, ['Browse', 'Title substring', 'Year range', 'Action', 'Combined', 'Top 80']))
glabels = dict(zip(GW, ['Action', 'Action + Thriller', 'Genres + year']))
clabels = dict(zip(C, ['Baseline', 'Targeted', 'All five']))


def val(v):
    return f'{v:,.3f}'


def pm(m, sd):
    return val(m) + r' $\pm$ ' + val(sd)


def table(name, caption, label, columns, align, rows, note):
    if args.figures:
        return
    lines = [
        r'\begin{table}[htbp]',
        r'\centering',
        r'\small',
        r'\caption{' + caption + '}',
        r'\label{' + label + '}',
        r'\setlength{\tabcolsep}{3.5pt}',
        r'\begin{tabular}{' + align + '}',
        r'\toprule',
        ' & '.join(columns) + r' \\',
        r'\midrule',
    ]
    lines += [' & '.join(row) + r' \\' for row in rows]
    lines += [
        r'\bottomrule',
        r'\end{tabular}',
        r'\par\smallskip',
        r'{\footnotesize ' + note + r'\par}',
        r'\end{table}',
    ]
    (TEX / (name + '.tex')).write_text('\n'.join(lines) + '\n', encoding='utf-8')


x = ss.set_index(['workload', 'configuration'])
table(
    'table05_search',
    'Search latency by index configuration.',
    'tab:search_indexes',
    ['Workload', 'Base', 'Title', 'Year', 'Pop.', 'Poster/pop.', 'All'],
    'lrrrrrr',
    [[labels[w]] + [val(x.loc[(w, k)].mean_ms) for k in S] for w in W],
    r'Mean time (ms); five timed executions per combination. Full sample SDs and all raw trials are in the supporting CSVs.',
)
x = gs.set_index(['workload', 'formulation', 'configuration'])
table(
    'table06_genre',
    'Genre query formulations and the reverse index.',
    'tab:genre_queries',
    ['Workload', 'Method', 'Original (ms)', 'Reverse (ms)'],
    'llrr',
    [
        [
            glabels[w] if i == 0 else '',
            f,
            *[pm(x.loc[(w, f, k)].mean_ms, x.loc[(w, f, k)].sd_ms) for k in G],
        ]
        for w in GW
        for i, f in enumerate(F)
    ],
    r'Mean $\pm$ sample SD; $n=5$ timed executions per combination. All formulations returned the same ordered records in the instrumented test.',
)
x = qs.set_index(['rows', 'workload', 'configuration'])
table(
    'table07_scaling',
    'Query performance across catalog sizes.',
    'tab:index_scalability',
    ['Rows', 'Workload', 'Baseline (ms)', 'Targeted (ms)', 'All five (ms)'],
    'rlrrr',
    [
        [
            f'{r:,}' if i == 0 else '',
            labels[w],
            *[pm(x.loc[(r, w, k)].mean_ms, x.loc[(r, w, k)].sd_ms) for k in C],
        ]
        for r in R
        for i, w in enumerate(SW)
    ],
    r'Mean $\pm$ sample SD across three independent database builds; each build mean uses three timed executions. All queries use the same SQL across index configurations.',
)
x = cs.set_index(['rows', 'configuration'])
table(
    'table08_index_costs',
    'Storage and maintenance cost of secondary indexes.',
    'tab:index_costs',
    ['Rows', 'Indexes', 'Size (MiB)', r'Extra (\%)', 'Build (ms)', 'Insert (ms)'],
    'rlrrrr',
    [
        [
            f'{r:,}' if i == 0 else '',
            clabels[k],
            f'{x.loc[(r,k)].indexed_bytes/1048576:.3f}',
            f'{x.loc[(r,k)].storage_overhead_pct:.1f}',
            pm(x.loc[(r, k)].index_creation_mean_ms, x.loc[(r, k)].index_creation_sd_ms),
            pm(x.loc[(r, k)].insertion_mean_ms, x.loc[(r, k)].insertion_sd_ms),
        ]
        for r in R
        for i, k in enumerate(C)
    ],
    r'Three independent builds per configuration. Timings are mean $\pm$ sample SD. Size is measured before the additional 10\% insertion workload; insert timing includes movie--genre links.',
)
if not args.figures:
    (ROOT / 'report' / 'query_tables.tex').write_text(
        ''.join(
            r'\input{report/tables/' + f + '}\n'.replace('\\n', '\n')
            for f in ['table05_search', 'table06_genre', 'table07_scaling', 'table08_index_costs']
        ),
        encoding='utf-8',
    )
print(
    'Validated experiments 5–7: 180 search timings, 90 genre timings, 405 scale timings, 27 build summaries; 189 plans.'
)
print(
    'All expected combinations and result counts verified. Targeted and all-five plans match in all 15 size/workload pairs.'
)
print(
    'Experiment 7 SD calculated across three build means; no pseudoreplication of within-build observations.'
)
if args.figures:
    from query_publication import FIGURES, render_query_figures

    render_query_figures(ROOT, s, ss, g, bm, qs, c, cs)
    print(f'Wrote {len(FIGURES)} query figures (PDF + PNG) and their LaTeX environments.')
else:
    print('Wrote 8 CSV summaries and 4 LaTeX tables.')
