"""Validate and summarize Experiment 8. Python 3.9+, standard library only."""

import csv
import math
import statistics as stats
from pathlib import Path
from collections import defaultdict

ROOT = Path(__file__).resolve().parents[1]
RESULTS = ROOT / 'results'
TABLES = ROOT / 'analysis' / 'tables'
REPORT = ROOT / 'report' / 'tables'
WORKLOADS = {
    'BROWSE': ('Browse', 9825),
    'TITLE_STAR': ('Title search', 75),
    'YEAR': ('Year filter', 2573),
    'ACTION': ('Action', 2703),
    'ACTION_THRILLER': ('Action + Thriller', 1048),
    'COMBINED': ('Genres + year', 295),
    'TITLE_GENRE_YEAR': ('Title + genre + year', 38),
    'TOP_80': ('Top 80', 80),
}
CONFIGS = ('BEFORE', 'AFTER')


def load(name):
    with (RESULTS / name).open(encoding='utf-8-sig', newline='') as f:
        return list(csv.DictReader(f))


def write_csv(name, rows):
    with (TABLES / name).open('w', encoding='utf-8', newline='') as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)


def table(name, caption, label, cols, header, body, note):
    text = (
        '\\begin{table}[htbp]\n\\centering\n\\small\n\\caption{'
        + caption
        + '}\n\\label{'
        + label
        + '}\n\\setlength{\\tabcolsep}{4pt}\n\\begin{tabular}{'
        + cols
        + '}\n\\toprule\n'
        + header
        + ' \\\\\n\\midrule\n'
        + '\n'.join(s + ' \\\\' for s in body)
        + '\n\\bottomrule\n\\end{tabular}\n\\par\\smallskip\n{\\footnotesize '
        + note
        + '\\par}\n\\end{table}\n'
    )
    (REPORT / name).write_text(text, encoding='utf-8')


def main():
    TABLES.mkdir(parents=True, exist_ok=True)
    REPORT.mkdir(parents=True, exist_ok=True)
    data = load('catalog_optimization_performance.csv')
    plans = load('catalog_optimization_plans.csv')
    with (RESULTS / 'catalog_optimization_metadata.txt').open(
        encoding='utf-8-sig', newline=''
    ) as f:
        meta_rows = list(csv.reader(f))
    assert all(len(r) == 3 and r[0] == 'PRODMETA' for r in meta_rows)
    meta = {r[1]: r[2] for r in meta_rows}
    assert len(meta) == len(meta_rows) == 6
    assert meta['movies'] == '9825' and meta['trials'] == '10' and meta['warmups'] == '3'
    groups = defaultdict(list)
    keys = set()
    for r in data:
        c, w, t = r['configuration'], r['workload'], int(r['trial'])
        v = float(r['elapsed_ms'])
        k = (c, w, t)
        assert c in CONFIGS and w in WORKLOADS and 1 <= t <= 10 and k not in keys
        assert math.isfinite(v) and v > 0 and int(r['result_count']) == WORKLOADS[w][1]
        keys.add(k)
        groups[c, w].append(v)
    assert keys == {(c, w, t) for c in CONFIGS for w in WORKLOADS for t in range(1, 11)}
    p = {(r['configuration'], r['workload']): r['query_plan'] for r in plans}
    assert len(plans) == len(p) == 16 and set(p) == {(c, w) for c in CONFIGS for w in WORKLOADS}
    assert all(p.values())
    for w in ('BROWSE', 'TITLE_STAR', 'YEAR'):
        assert p['BEFORE', w] == p['AFTER', w]
    for w in ('ACTION', 'ACTION_THRILLER', 'COMBINED', 'TITLE_GENRE_YEAR'):
        assert (
            'CORRELATED SCALAR SUBQUERY' in p['BEFORE', w]
            and 'idx_movie_genres_reverse' in p['AFTER', w]
        )
    assert (
        'idx_movies_poster_popularity' in p['AFTER', 'TOP_80']
        and 'COVERING INDEX' in p['AFTER', 'TOP_80']
    )
    summary = []
    rows = []
    for w, (name, count) in WORKLOADS.items():
        a, b = groups['BEFORE', w], groups['AFTER', w]
        ma, mb = stats.mean(a), stats.mean(b)
        sa, sb = stats.stdev(a), stats.stdev(b)
        speed = ma / mb
        reduction = 100 * (1 - mb / ma)
        summary.append(
            dict(
                workload=w,
                display_name=name,
                result_count=count,
                n_per_configuration=len(a),
                before_mean_ms=ma,
                before_sd_ms=sa,
                after_mean_ms=mb,
                after_sd_ms=sb,
                speedup=speed,
                reduction_pct=reduction,
            )
        )
        rows.append(
            f'{name} & {ma:.3f} $\\pm$ {sa:.3f} & {mb:.3f} $\\pm$ {sb:.3f} & {speed:.2f}$\\times$'
        )
    write_csv('catalog_optimization_summary.csv', summary)
    a, b = int(meta['baseline_bytes']), int(meta['indexed_bytes'])
    assert 0 < a < b
    write_csv(
        'catalog_optimization_storage.csv',
        [
            dict(
                baseline_bytes=a,
                indexed_bytes=b,
                additional_bytes=b - a,
                additional_kib=(b - a) / 1024,
                baseline_mib=a / 1048576,
                indexed_mib=b / 1048576,
                increase_pct=100 * (b - a) / a,
            )
        ],
    )
    table(
        'table10_catalog_performance.tex',
        'Catalog query performance before and after optimization.',
        'tab:catalog_optimization_performance',
        'lrrr',
        'Workload & Before (ms) & After (ms) & Speedup',
        rows,
        'Mean $\\pm$ sample SD; ten timed executions per configuration on one pair of database copies. Speedup = before/after mean. Top 80 measures only the deterministic ID selection query, not the full recommendation or UI pipeline.',
    )
    table(
        'table09_catalog_decisions.tex',
        'Selection of catalog optimizations.',
        'tab:catalog_optimization_decisions',
        r'p{0.31\linewidth}lp{0.43\linewidth}',
        'Optimization & Decision & Rationale',
        [
            'Poster/popularity index & Adopted & Efficient ordered, covering top-N lookup.',
            'Reverse genre index & Adopted & Supports genre-first access paths.',
            'JOIN genre filtering & Adopted & Preserves all-selected-genres semantics.',
            'Title index & Not adopted & Not used for substring search.',
            'Release-year index & Not adopted & Mixed results for year filters.',
            'Standalone popularity index & Not adopted & Mixed results across workloads.',
        ],
        'Decisions are based on the tested catalog workloads; they do not establish a universally optimal index set.',
    )
    msg = f'PASS: {len(data)} distinct timing rows; {len(plans)} distinct query plans; all expected result counts match.\nPASS: expected query-plan transitions confirmed.\nSQLite {meta["sqlite_version"]}; {meta["movies"]} movies; {meta["warmups"]} warmups; {meta["trials"]} trials.\nStorage: {a} -> {b} bytes (+{b-a} bytes; +{100*(b-a)/a:.4f}%).\nFunctional test counts taken from the recorded test output; tests were not rerun.\n'
    (ROOT / 'analysis' / 'catalog_validation_output.txt').write_text(msg, encoding='utf-8')
    print(msg, end='')


if __name__ == '__main__':
    main()
