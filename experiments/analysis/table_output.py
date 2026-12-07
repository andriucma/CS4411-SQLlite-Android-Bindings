"""Write the LaTeX tables for experiments 1 to 4."""

SCENARIOS = ("EXCLUSIVE_READER", "NON_EXCLUSIVE_READER", "COMPETING_WRITER")
PROBES = ("Exclusive reader", "Non-exclusive reader", "Competing writer")
SIZES = (1000, 10000)


def write_latex_tables(root, T, J, C, S):
    dest = root / 'report'
    dest.mkdir(exist_ok=True)
    tables = dest / 'tables'
    tables.mkdir(exist_ok=True)

    def n(x, dec=2):
        return f'{x:,.{dec}f}'

    def ms(z, dec=2):
        return n(z.mean_ms, dec) + r' $\pm$ ' + n(z.sd_ms, dec)

    def table(name, caption, label, cols, head, lines, note):
        text = (
            '\\begin{table}[htbp]\n\\centering\n\\small\n\\caption{'
            + caption
            + '}\n\\label{'
            + label
            + '}\n\\setlength{\\tabcolsep}{4pt}\n\\begin{tabular}{'
            + cols
            + '}\n\\toprule\n'
            + head
            + r' \\'
            + '\n\\midrule\n'
            + '\n'.join(' & '.join(l) + r' \\' for l in lines)
            + '\n\\bottomrule\n\\end{tabular}\n\\par\\smallskip\n{\\footnotesize '
            + note
            + '\\par}\n\\end{table}\n'
        )
        (tables / (name + '.tex')).write_text(text, encoding='utf8')

    lines = []
    for r in SIZES:
        d = T.query('rows==@r and mode=="INDIVIDUAL"').iloc[0]
        w = T.query('rows==@r and mode=="BATCHED"').iloc[0]
        lines.append([f'{r:,}', ms(d), ms(w), n(d.mean_ms / w.mean_ms, 1) + r'$\times$'])
    table(
        'table01_transactions',
        'Transaction batching performance.',
        'tab:transactions',
        'rrrr',
        'Records & Individual (ms) & Batched (ms) & Speedup',
        lines,
        r'Mean $\pm$ sample SD; $n=3$ per configuration. Speedup is the ratio of mean times.',
    )
    lines = []
    for r in SIZES:
        for st in ['INDIVIDUAL', 'BATCHED']:
            d = J.query('rows==@r and strategy==@st and journal_mode=="DELETE"').iloc[0]
            w = J.query('rows==@r and strategy==@st and journal_mode=="WAL"').iloc[0]
            lines.append(
                [f'{r:,}', st.title(), ms(d), ms(w), n(d.mean_ms / w.mean_ms, 2) + r'$\times$']
            )
    table(
        'table02_journaling',
        'DELETE and WAL insertion performance.',
        'tab:journaling',
        'rlrrr',
        'Records & Strategy & DELETE (ms) & WAL (ms) & Ratio',
        lines,
        r'Mean $\pm$ sample SD; $n=3$. Total time includes the final explicit WAL checkpoint. Ratio = DELETE/WAL mean time.',
    )
    lines = []
    for sc, lab in zip(SCENARIOS, PROBES):
        for mode in ['DELETE', 'WAL']:
            z = C.query('scenario==@sc and journal_mode==@mode').iloc[0]
            lines.append(
                [
                    lab,
                    mode,
                    ms(z, 3),
                    f'{int(z.completed_before_commit)}/3',
                    str(int(z.observed_value)),
                    str(int(z.final_value)),
                ]
            )
    table(
        'table03_concurrency',
        'Concurrent access and observed values.',
        'tab:concurrency',
        'llrrrr',
        r'Probe & Mode & Latency (ms) & Precommit & Value & Final',
        lines,
        r'Mean $\pm$ sample SD; $n=3$. Precommit counts probes completing before the writer began committing; Value is the value observed by the probe (after its own update for competing writers).',
    )
    lines = []
    for _, z in S.iterrows():
        lines.append(
            [
                f'{int(z.rows):,}',
                str(int(z.page_size / 1024)),
                f'{int(z.populated_bytes/1024):,}',
                f'{int(z.deleted_freelist):,}',
                f'{int(z.vacuumed_bytes/1024):,}',
                n(z.reclaimed_pct, 1) + r'\%',
                ms(z),
            ]
        )
    table(
        'table04_storage',
        'Page allocation, space reclamation and VACUUM time.',
        'tab:storage',
        'rrrrrrr',
        r'Rows & Page (KiB) & Initial (KiB) & Free pages & Final (KiB) & Reclaimed & VACUUM (ms)',
        lines,
        r'Physical measurements were identical over three trials; runtime is mean $\pm$ sample SD. Initial and post-deletion file sizes were identical; free pages are measured after deletion, and final size after VACUUM.',
    )
    (dest / 'tables.tex').write_text(
        '\n'.join(
            '\\input{report/tables/' + name + '}'
            for name in [
                'table01_transactions',
                'table02_journaling',
                'table03_concurrency',
                'table04_storage',
            ]
        )
        + '\n',
        encoding='utf8',
    )
