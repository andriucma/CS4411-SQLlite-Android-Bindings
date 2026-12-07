"""Report-width plots and LaTeX figure environments for experiments 5–7."""

from dataclasses import dataclass

from publication import (
    BLUE, FIGURE_WIDTH, GREEN, INK, ORANGE, STYLE, canvas, categories,
    log_axis, plt, save, series_legend, style_axis, timing_cluster,
)

SEARCH = (
    ("TITLE", "Title", BLUE, "o"),
    ("YEAR", "Year", ORANGE, "s"),
    ("POPULARITY", "Popularity", GREEN, "^"),
    ("POSTER_POPULARITY", "Poster + popularity", "#665383", "D"),
    ("ALL_FOUR", "All four", "#555d65", "P"),
)
GENRE_INDEXES = (
    ("BASELINE", "Original indexes", BLUE, "o"),
    ("REVERSE", "With reverse index", ORANGE, "s"),
)
SCALE = (
    ("BASELINE", "Baseline", BLUE, "o"),
    ("TARGETED", "Targeted (3)", ORANGE, "s"),
    ("ALL_FIVE", "All five", GREEN, "^"),
)
WORKLOADS = (
    ("TITLE_STAR", "Title substring"),
    ("YEAR_2010_2019", "Year range"),
    ("GENRE_ACTION", "Action"),
    ("COMBINED", "Combined filters"),
)
GENRES = (
    ("ACTION", "Action"),
    ("ACTION_THRILLER", "Action + Thriller"),
    ("ACTION_THRILLER_YEAR", "Genres + year"),
)
METHODS = ("EXISTS", "JOIN", "IN")
CATALOGS = (1000, 9825, 100000)
REPRESENTATIVE_ROWS = 100000
BAND = "#f5f7f8"
REFERENCE = "#626b73"
MIB = 1024 ** 2

TRIAL_NOTE = (
    r"Filled markers show means, open markers show the five timed runs, "
    r"and whiskers show $\pm$1 sample SD."
)
BUILD_NOTE = (
    r"Open markers show three build means (three timed runs per build). "
    r"Filled markers and whiskers show the mean and $\pm$1 sample SD across builds."
)
CONFIG_NOTE = (
    r"Targeted uses the release-year, poster/popularity and reverse-genre indexes. "
    r"All five adds the title and popularity indexes."
)


@dataclass(frozen=True)
class Figure:
    filename: str
    label: str
    caption: str


FIGURES = (
    Figure(
        "query_search_relative", "fig:query-search-relative",
        r"Secondary-index timings relative to the no-secondary-index baseline. "
        r"Each point divides two five-run means for the same workload. Lower is faster. "
        r"The title-only index left substring latency close to baseline. The popularity-only "
        r"index improved browsing and slowed combined filtering in this run.",
    ),
    Figure(
        "query_search_top80", "fig:query-search-top80",
        r"Top-80 recommendation query in the original catalog. The poster/popularity "
        r"index gave the lowest mean latency among the six tested configurations. "
        + TRIAL_NOTE,
    ),
    Figure(
        "query_genre_formulations", "fig:query-genre-formulations",
        r"EXISTS, JOIN and IN with the original indexes and with the added reverse genre "
        r"index. Multi-genre filters required both Action and Thriller. Indexed JOIN had "
        r"the lowest means for these workloads, with IN close in some cases. " + TRIAL_NOTE,
    ),
    Figure(
        "query_scalability_top80", "fig:query-scalability-top80",
        r"Top-80 latency across reconstructed catalog sizes. Baseline uses no secondary "
        r"indexes. " + CONFIG_NOTE + " " + BUILD_NOTE,
    ),
    Figure(
        "query_scalability_other", "fig:query-scalability-other",
        r"Query latency relative to the no-secondary-index mean for each catalog size "
        r"and workload. The baseline mean is held fixed at 1$\times$. "
        r"The broad year range was slower with either index set at 100,000 movies. " + BUILD_NOTE,
    ),
    Figure(
        "query_index_storage", "fig:query-index-storage",
        r"Database file size at 100,000 movies, before the additional insertion workload. "
        r"File size was identical across the three builds for each configuration.",
    ),
    Figure(
        "query_index_timing", "fig:query-index-timing",
        r"Index creation and subsequent insertion at 100,000 initial movies. The insert "
        r"workload added 10,000 movies and their genre links. The baseline created zero "
        r"secondary indexes. Open markers show builds. Filled markers and whiskers show "
        r"the mean and $\pm$1 sample SD across three builds.",
    ),
)


def panel(fig, height, left, bottom, width, plot_height):
    """Position an axis in inches within the common A4 figure width."""
    return fig.add_axes(
        [left / FIGURE_WIDTH, bottom / height, width / FIGURE_WIDTH, plot_height / height]
    )


def grouped_rows(ax, labels, *, shade=True):
    ax.set_yticks(range(len(labels)), labels)
    ax.set_ylim(len(labels) - 0.5, -0.5)
    if shade:
        for i in range(1, len(labels), 2):
            ax.axhspan(i - 0.5, i + 0.5, facecolor=BAND, zorder=0)


def ratio_ticks(axis, values):
    axis.set_ticks(values, [f"{value:g}×" for value in values])


def search_relative(summary):
    fig, ax = canvas(2.60, left=1.31, right=0.24, top=0.40)
    style_axis(ax, grid="x")
    workloads = (("BROWSE", "Browse"), *WORKLOADS)
    grouped_rows(ax, [label for _, label in workloads])
    ax.axvline(1, color=REFERENCE, linewidth=0.9, linestyle=(0, (3.5, 2.2)), zorder=2)
    means = summary.set_index(["workload", "configuration"]).mean_ms
    for i, (workload, _) in enumerate(workloads):
        baseline = means.loc[(workload, "BASELINE")]
        for j, (key, _, color, marker) in enumerate(SEARCH):
            location = i + (j - 2) * 0.175
            ax.plot(means.loc[(workload, key)] / baseline, location, color=color,
                    marker=marker, markersize=4.3, linestyle="none", zorder=4)
    ratio_ticks(ax.xaxis, [0.75, 1, 1.25, 1.5, 1.75, 2])
    ax.set_xlim(0.62, 2.07)
    ax.set_xlabel("Mean latency relative to baseline")
    series_legend(fig, SEARCH, x=0.50)
    return fig


def search_top80(raw):
    fig, ax = canvas(2.75, left=1.53, right=0.20, top=0.18)
    style_axis(ax, grid="x")
    configs = (("BASELINE", "Baseline", BLUE, "o"), *SEARCH)
    grouped_rows(ax, [label for _, label, _, _ in configs])
    top = raw[raw.workload == "TOP_80"]
    for i, (key, _, color, marker) in enumerate(configs):
        values = top[top.configuration == key].sort_values("trial").elapsed_ms.to_numpy()
        timing_cluster(ax, i - 0.186, values, color, marker, horizontal=True,
                       step=0.125, mean_offset=0.13, markersize=2.9)
    log_axis(ax.xaxis, [0.03, 0.1, 0.3, 1, 2], (0.025, 2.55))
    ax.set_xlabel("Top-80 query latency (ms, log scale)")
    return fig


def genre_formulations(raw):
    height = 3.12
    fig = plt.figure(figsize=(FIGURE_WIDTH, height))
    for index, (workload, title) in enumerate(GENRES):
        ax = panel(fig, height, 0.70 + index * 1.69, 0.53, 1.53, 1.97)
        style_axis(ax, grid="x")
        grouped_rows(ax, METHODS if index == 0 else ("", "", ""))
        ax.set_ylim(2.56, -0.56)
        ax.set_title(title, loc="left", pad=6, fontsize=9.3)
        group = raw[raw.workload == workload]
        for i, method in enumerate(METHODS):
            for offset, (key, _, color, marker) in zip((-0.25, 0.25), GENRE_INDEXES):
                trials = group[(group.formulation == method) & (group.configuration == key)]
                values = trials.sort_values("trial").elapsed_ms.to_numpy()
                timing_cluster(ax, i + offset - 0.075, values, color, marker,
                               horizontal=True, step=0.065, mean_offset=0.13,
                               markersize=2.6)
        ax.set_xticks([0, 5, 10, 15, 20])
        ax.set_xlim(0, 25.5)
    fig.text(0.55, 0.055, "Query latency (ms)", ha="center", fontsize=9.3)
    series_legend(fig, GENRE_INDEXES, x=0.55)
    return fig


def plot_scale_groups(ax, builds, series, *, baseline_means=None):
    """Draw three build means per group, using a fixed reference for ratios."""
    grouped = builds.set_index(["rows", "configuration", "build"]).sort_index()
    offsets = (-0.30, 0, 0.30) if len(series) == 3 else (-0.235, 0.235)
    for i, rows in enumerate(CATALOGS):
        denominator = 1 if baseline_means is None else baseline_means.loc[rows]
        for offset, (key, _, color, marker) in zip(offsets, series):
            values = grouped.loc[(rows, key)].build_mean_ms.to_numpy() / denominator
            timing_cluster(ax, i + offset, values, color, marker, step=0.053,
                           mean_offset=0.097, markersize=3.1)


def scaling_top80(build_means):
    fig, ax = canvas(2.28)
    style_axis(ax)
    plot_scale_groups(ax, build_means[build_means.workload == "TOP_80"], SCALE)
    categories(ax, CATALOGS, "Catalog size (movies)")
    log_axis(ax.yaxis, [0.1, 0.3, 1, 3, 10], (0.07, 22))
    ax.set_ylabel("Query latency (ms, log scale)")
    series_legend(fig, SCALE, x=0.56)
    return fig


def scaling_other(build_means, summary):
    height = 3.44
    fig = plt.figure(figsize=(FIGURE_WIDTH, height))
    for i, (workload, title) in enumerate(WORKLOADS):
        column = i % 2
        row = i // 2
        ax = panel(fig, height, 0.79 + column * 2.54, 1.92 - row * 1.36, 2.23, 1.02)
        style_axis(ax)
        data = build_means[build_means.workload == workload]
        baseline = summary[(summary.workload == workload) & (summary.configuration == "BASELINE")]
        plot_scale_groups(ax, data, SCALE[1:], baseline_means=baseline.set_index("rows").mean_ms)
        categories(ax, CATALOGS)
        ax.set_xlabel("")
        ax.set_title(title, loc="left", pad=5, fontsize=9.3)
        ax.axhline(1, color=REFERENCE, linewidth=0.85, linestyle=(0, (3.5, 2.2)), zorder=2)
        ratio_ticks(ax.yaxis, [0.5, 1, 1.5])
        ax.set_ylim(0.37, 1.55)
        if row == 0:
            ax.tick_params(axis="x", labelbottom=False)
        if column:
            ax.tick_params(axis="y", labelleft=False, length=0)
    fig.text(0.032, 0.515, "Latency relative to baseline", rotation=90,
             va="center", ha="center", fontsize=9.3)
    fig.text(0.55, 0.045, "Catalog size (movies)", ha="center", fontsize=9.3)
    series_legend(fig, SCALE[1:], x=0.55)
    return fig


def index_storage(cost_summary):
    fig, ax = canvas(2.08, left=1.27, right=0.36, top=0.16)
    style_axis(ax, grid="x")
    summary = cost_summary.set_index(["rows", "configuration"])
    grouped_rows(ax, [label for _, label, _, _ in SCALE], shade=False)
    for i, (key, _, color, _) in enumerate(SCALE):
        size = summary.loc[(REPRESENTATIVE_ROWS, key)].indexed_bytes / MIB
        ax.barh(i, size, height=0.52, color=color, zorder=3)
        ax.annotate(f"{size:.3f}", (size, i), xytext=(5, 0), textcoords="offset points",
                    va="center", color=INK, fontsize=8.7)
    ax.set_xticks([0, 10, 20, 30, 40, 50])
    ax.set_xlim(0, 51)
    ax.set_xlabel("Database file size (MiB)")
    return fig


def index_timing(costs):
    height = 2.33
    fig = plt.figure(figsize=(FIGURE_WIDTH, height))
    group = costs[costs.rows == REPRESENTATIVE_ROWS]
    for i, (metric, title) in enumerate((
        ("index_creation_ms", "Index creation"),
        ("insertion_ms", "Additional inserts"),
    )):
        ax = panel(fig, height, 1.11 + i * 2.28, 0.53, 2.17, 1.38)
        style_axis(ax, grid="x")
        labels = [label for _, label, _, _ in SCALE] if i == 0 else ("", "", "")
        grouped_rows(ax, labels)
        ax.set_title(title, loc="left", pad=6, fontsize=9.3)
        for j, (key, _, color, marker) in enumerate(SCALE):
            values = group[group.configuration == key].sort_values("build")[metric].to_numpy()
            timing_cluster(ax, j - 0.054, values, color, marker, horizontal=True,
                           step=0.12, mean_offset=0.16, markersize=3.15)
        ax.set_xticks([0, 100, 200, 300, 400, 500])
        ax.set_xlim(-18, 525)
    fig.text(0.58, 0.06, "Time (ms)", ha="center", fontsize=9.3)
    return fig


def write_latex(root):
    report = root / "report"
    snippets = report / "figures"
    snippets.mkdir(parents=True, exist_ok=True)
    includes = []
    for item in FIGURES:
        text = (
            "\\begin{figure}[htbp]\n"
            "\\centering\n"
            f"\\includegraphics[width=\\linewidth]{{figures/report/{item.filename}.pdf}}\n"
            f"\\caption{{{item.caption}}}\n"
            f"\\label{{{item.label}}}\n"
            "\\end{figure}\n"
        )
        (snippets / f"{item.filename}.tex").write_text(text, encoding="utf-8")
        includes.append(f"\\input{{report/figures/{item.filename}}}\n")
    (report / "query_figures.tex").write_text("".join(includes), encoding="utf-8")


def render_query_figures(root, search, search_summary, genre, build_means, scale_summary,
                         costs, cost_summary):
    """Render only the query figures and write their independent LaTeX include."""
    directory = root / "figures" / "report"
    directory.mkdir(parents=True, exist_ok=True)
    with plt.rc_context(STYLE):
        draw = (
            lambda: search_relative(search_summary),
            lambda: search_top80(search),
            lambda: genre_formulations(genre),
            lambda: scaling_top80(build_means),
            lambda: scaling_other(build_means, scale_summary),
            lambda: index_storage(cost_summary),
            lambda: index_timing(costs),
        )
        for item, chart in zip(FIGURES, draw, strict=True):
            save(chart(), directory / item.filename)
    write_latex(root)
