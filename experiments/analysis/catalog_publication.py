"""Build the report figures for the verified Experiment 8 data."""

import csv
from pathlib import Path

from matplotlib.patches import FancyArrowPatch

from publication import (
    BLUE, FIGURE_WIDTH, INK, MUTED, ORANGE, STYLE, canvas, plt, save, style_axis,
)

ROOT = Path(__file__).resolve().parents[1]
TABLES = ROOT / "analysis" / "tables"
RESULTS = ROOT / "results"
KIB = 1024

FIGURES = (
    (
        "catalog_latency_reduction",
        "fig:catalog-latency-reduction",
        r"Reduction in mean SQL latency after adding two indexes and rewriting genre "
        r"filters as JOINs. Each mean uses ten timed repetitions on one pair of warmed "
        r"database copies. The year filter was slower in this run. Top~80 measures "
        r"deterministic ID selection. The timings cover SQL execution and cursor materialization.",
    ),
    (
        "catalog_storage_tradeoff",
        "fig:catalog-storage-tradeoff",
        r"Main SQLite catalog file before and after adding the two indexes. "
        r"The orange segment shows the additional 468\,KiB (13.75\%).",
    ),
    (
        "catalog_action_query_plan",
        "fig:catalog-action-query-plan",
        r"Schematic of the recorded single-genre ACTION query plans. The arrows follow the "
        r"listing order in SQLite's \texttt{EXPLAIN QUERY PLAN} output. Before, the membership "
        r"lookup is correlated with the movie scan. After, the reverse covering index supplies "
        r"movie IDs for primary-key lookups. Both plans use a temporary B-tree for sorting.",
    ),
)

# The diagram groups plan entries into three readable steps per configuration.
ACTION_PLAN = (
    (
        "BEFORE",
        (
            "SCAN movies",
            "CORRELATED SCALAR SUBQUERY 1",
            "SEARCH movie_genres USING PRIMARY KEY (movie_id=? AND genre_id=?)",
            "USE TEMP B-TREE FOR ORDER BY",
        ),
        (
            ("Scan movies",),
            ("Correlated lookup", "movie_genres primary key", "(movie_id, genre_id)"),
            ("Sort for ORDER BY", "Temporary B-tree"),
        ),
    ),
    (
        "AFTER",
        (
            "SEARCH mg0 USING COVERING INDEX idx_movie_genres_reverse (genre_id=?)",
            "SEARCH movies USING INTEGER PRIMARY KEY (rowid=?)",
            "USE TEMP B-TREE FOR ORDER BY",
        ),
        (
            ("Search covering index", "idx_movie_genres_reverse", "(genre_id, movie_id)"),
            ("Look up movies", "Integer primary key (rowid)"),
            ("Sort for ORDER BY", "Temporary B-tree"),
        ),
    ),
)


def read_csv(path):
    with path.open(encoding="utf-8-sig", newline="") as source:
        return list(csv.DictReader(source))


def signed_label(value, spec):
    return format(value, spec).replace("-", "\N{MINUS SIGN}")


def latency_reduction(summary):
    fig, ax = canvas(3.23, left=1.53, right=0.18, top=0.16)
    style_axis(ax, grid="x")
    values = [float(row["reduction_pct"]) for row in summary]
    labels = ["Top 80 IDs" if row["workload"] == "TOP_80" else row["display_name"]
              for row in summary]
    ax.set_yticks(range(len(labels)), labels)
    ax.set_ylim(len(labels) - 0.48, -0.52)
    ax.axvline(0, color="#727a81", linewidth=0.8, zorder=2)

    for y, value in enumerate(values):
        positive = value >= 0
        ax.barh(y, value, height=0.54, color=BLUE if positive else ORANGE, zorder=3)
        ax.annotate(
            signed_label(value, ".1f") + "%", (value, y),
            xytext=(5 if positive else -5, 0), textcoords="offset points",
            ha="left" if positive else "right", va="center", fontsize=8.8,
        )

    ticks = [-20, 0, 20, 40, 60, 80, 100]
    ax.set_xticks(ticks, [signed_label(value, "d") for value in ticks])
    ax.set_xlim(min(-26, min(values) - 18), max(113, max(values) + 18))
    ax.set_xlabel("Reduction in mean SQL latency (%)")
    return fig


def storage_tradeoff(storage):
    fig, ax = canvas(1.72, left=0.78, right=0.20, top=0.18)
    style_axis(ax, grid="x")
    before = int(storage["baseline_bytes"]) / KIB
    after = int(storage["indexed_bytes"]) / KIB

    ax.barh([0, 1], [before, before], height=0.50, color=BLUE, zorder=3)
    ax.barh(1, after - before, left=before, height=0.50, color=ORANGE, zorder=3)
    for y, size in enumerate((before, after)):
        ax.annotate(f"{size:,.0f}", (size, y), xytext=(5, 0),
                    textcoords="offset points", va="center", fontsize=8.8)
    ax.set_yticks([0, 1], ["Before", "After"])
    ax.set_ylim(1.52, -0.52)
    ax.set_xticks([0, 1000, 2000, 3000, 4000], ["0", "1,000", "2,000", "3,000", "4,000"])
    ax.set_xlim(0, max(4480, after * 1.16))
    ax.set_xlabel("Catalog file size (KiB)")
    return fig


def plan_schematic(plans):
    action = {
        row["configuration"]: tuple(row["query_plan"].split(" | "))
        for row in plans if row["workload"] == "ACTION"
    }
    expected = {config: recorded for config, recorded, _ in ACTION_PLAN}
    if action != expected:
        raise ValueError("Recorded ACTION plans differ from the schematic. Review the diagram.")

    height = 1.60
    fig = plt.figure(figsize=(FIGURE_WIDTH, height))
    fig.text(0.50, 0.924, "Recorded ACTION query plans (schematic)",
             ha="center", va="center", fontsize=9.1, color=MUTED)
    headings = [(0.669, BLUE), (0.328, ORANGE)]
    centers = (0.260, 0.559, 0.858)
    for (config, _, steps), (y, color) in zip(ACTION_PLAN, headings, strict=True):
        fig.text(0.028, y, config.title(), ha="left", va="center",
                 fontsize=9.4, color=color, weight="semibold")
        for x, lines in zip(centers, steps, strict=True):
            fig.text(x, y, lines[0], ha="center", va="center", fontsize=8.8, color=INK)
            for i, line in enumerate(lines[1:], start=1):
                family = "DejaVu Sans Mono" if line == "idx_movie_genres_reverse" else "DejaVu Sans"
                fig.text(x, y - i * 0.094, line, ha="center", va="center",
                         fontsize=8.0, color=MUTED, family=family)
        for start, end in ((0.404, 0.442), (0.700, 0.739)):
            fig.add_artist(FancyArrowPatch(
                (start, y), (end, y), transform=fig.transFigure, arrowstyle="-|>",
                mutation_scale=7.0, linewidth=0.75, color=MUTED, shrinkA=0, shrinkB=0,
            ))
    return fig


def write_latex(root):
    report = root / "report"
    snippets = report / "figures"
    snippets.mkdir(parents=True, exist_ok=True)
    manifest = []
    for filename, label, caption in FIGURES:
        snippet = (
            "\\begin{figure}[htbp]\n"
            "\\centering\n"
            f"\\includegraphics[width=\\linewidth]{{figures/report/{filename}.pdf}}\n"
            f"\\caption{{{caption}}}\n"
            f"\\label{{{label}}}\n"
            "\\end{figure}\n"
        )
        (snippets / f"{filename}.tex").write_text(snippet, encoding="utf-8")
        manifest.append(f"\\input{{report/figures/{filename}}}\n")
    (report / "catalog_figures.tex").write_text("".join(manifest), encoding="utf-8")


def main():
    summary = read_csv(TABLES / "catalog_optimization_summary.csv")
    storage, = read_csv(TABLES / "catalog_optimization_storage.csv")
    plans = read_csv(RESULTS / "catalog_optimization_plans.csv")
    directory = ROOT / "figures" / "report"
    directory.mkdir(parents=True, exist_ok=True)
    with plt.rc_context(STYLE):
        figures = (
            latency_reduction(summary),
            storage_tradeoff(storage),
            plan_schematic(plans),
        )
        for (filename, _, _), fig in zip(FIGURES, figures, strict=True):
            save(fig, directory / filename)
    write_latex(ROOT)
    print("Wrote three Experiment 8 figures (vector PDF and 450 dpi PNG) and their LaTeX environments.")


if __name__ == "__main__":
    main()
