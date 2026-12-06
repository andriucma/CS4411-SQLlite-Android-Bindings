"""Draw the SQLite benchmark figures and write the report's LaTeX snippets."""

from pathlib import Path
from shutil import copyfile

import matplotlib

matplotlib.use("Agg")

import matplotlib.pyplot as plt
from matplotlib.lines import Line2D
from matplotlib.patches import Patch
from matplotlib.ticker import NullLocator

INK = "#24292e"
MUTED = "#4f575f"
BLUE = "#0072b2"
ORANGE = "#c04b14"
GREEN = "#087e65"
GRID = "#e1e5e8"

STRATEGIES = (("INDIVIDUAL", "Individual", BLUE, "o"),
              ("BATCHED", "Batched", ORANGE, "s"))
JOURNALS = (("DELETE", "DELETE", BLUE, "o"), ("WAL", "WAL", ORANGE, "s"))
PAGES = ((1024, "1 KiB", BLUE, "o"), (4096, "4 KiB", ORANGE, "s"),
         (16384, "16 KiB", GREEN, "^"))
PROBES = (("EXCLUSIVE_READER", "Exclusive reader"),
          ("NON_EXCLUSIVE_READER", "Non-exclusive reader"),
          ("COMPETING_WRITER", "Competing writer"))

INSERT_ROWS = (1000, 10000)
STORAGE_ROWS = (*INSERT_ROWS, 100000)
FIGURE_WIDTH = 14.66 / 2.54  # cm to inches, matching the preview's text block.
PNG_DPI = 450

STYLE = {
    "font.family": "DejaVu Sans",
    "font.size": 9,
    "axes.labelsize": 9.3,
    "axes.labelpad": 5,
    "axes.labelcolor": INK,
    "axes.edgecolor": "#747c83",
    "axes.linewidth": 0.6,
    "axes.spines.top": False,
    "axes.spines.right": False,
    "xtick.color": MUTED,
    "ytick.color": MUTED,
    "xtick.major.size": 2.8,
    "ytick.major.size": 2.8,
    "xtick.major.width": 0.6,
    "ytick.major.width": 0.6,
    "legend.fontsize": 8.7,
    "legend.frameon": False,
    "legend.handletextpad": 0.50,
    "legend.columnspacing": 1.55,
    "text.color": INK,
    "pdf.fonttype": 42,
    "savefig.facecolor": "white",
}

TRIAL_NOTE = (
    r"Filled markers show means, open markers show trials, "
    r"and whiskers show $\pm$1 sample SD ($n=3$)."
)
REPORT = (
    ("fig01_transactions", "fig:transactions",
     r"Insertion and commit time under DELETE journaling and FULL synchronization. "
     r"Batching reduced elapsed time at both workloads. The time axis is logarithmic. "
     + TRIAL_NOTE),
    ("fig02_journaling", "fig:journaling",
     r"Total time under DELETE and WAL with FULL synchronization, including the final "
     r"explicit WAL checkpoint. WAL reduced elapsed time for individual transactions. "
     r"Batched timings were similar across modes. " + TRIAL_NOTE),
    ("fig03_concurrency", "fig:concurrency",
     r"Probe latency while the first writer held a transaction open for a target "
     r"of 750\,ms. WAL readers could finish during an exclusive write. "
     r"Competing writers waited in both modes. Table~\ref{tab:concurrency} "
     r"reports completion relative to the start of commit and the values observed. "
     + TRIAL_NOTE),
    ("fig04_storage", "fig:storage",
     r"Allocated bytes per inserted row at three page sizes. At 1,000 rows, "
     r"16\,KiB pages used the most space per row. At 100,000 rows, the three "
     r"configurations used about 23 bytes per row. Physical measurements were "
     r"identical across all three trials per configuration."),
    ("page_allocation", "fig:page-allocation",
     r"Allocated pages in the populated database. Larger pages reduced "
     r"the page count at each workload. The count covers the entire file, "
     r"including metadata. Values were identical across the three trials."),
    ("fig05_reclamation", "fig:reclamation",
     r"File space with 4\,KiB pages and 100,000 initial rows. Deleting half the rows "
     r"moved pages onto the freelist without shrinking the file. VACUUM reclaimed "
     r"space and emptied the freelist. Each segment is page count times page size. "
     r"Space outside the freelist includes metadata and unused space within pages."),
    ("vacuum_runtime", "fig:vacuum-runtime",
     r"VACUUM runtime by initial workload and page size after deleting half the rows. "
     r"The three page sizes had similar runtimes at the two smaller workloads. "
     r"At 100,000 initial rows, the mean was lowest for 16\,KiB pages. " + TRIAL_NOTE),
)


def canvas(height, *, left=0.81, right=0.15, bottom=0.52, top=0.40):
    """Position a single axis using fixed margins in inches."""
    fig = plt.figure(figsize=(FIGURE_WIDTH, height))
    ax = fig.add_axes([
        left / FIGURE_WIDTH, bottom / height,
        1 - (left + right) / FIGURE_WIDTH, 1 - (bottom + top) / height,
    ])
    return fig, ax


def style_axis(ax, *, grid="y"):
    ax.set_axisbelow(True)
    ax.grid(axis=grid, color=GRID, linewidth=0.53)
    ax.tick_params(axis="both", which="major", pad=3.5)
    ax.tick_params(axis="x" if grid == "y" else "y", length=0)


def categories(ax, rows, label="Inserted rows"):
    ax.set_xticks(range(len(rows)), [f"{rows_count:,}" for rows_count in rows])
    ax.set_xlim(-0.52, len(rows) - 0.48)
    ax.set_xlabel(label)


def log_axis(axis, ticks, bounds):
    if axis == axis.axes.xaxis:
        axis.axes.set_xscale("log")
        axis.axes.set_xlim(bounds)
    else:
        axis.axes.set_yscale("log")
        axis.axes.set_ylim(bounds)
    axis.set_ticks(ticks, [f"{tick:,g}" for tick in ticks])
    axis.set_minor_locator(NullLocator())


def series_legend(fig, series, *, x=0.54, title=None):
    handles = [
        Line2D([], [], marker=marker, color=color, linestyle="none",
               markersize=5.0, label=label)
        for _, label, color, marker in series
    ]
    if title:
        handles.insert(0, Line2D([], [], linestyle="none", label=title))
    legend = fig.legend(handles=handles, loc="upper center",
                        bbox_to_anchor=(x, 0.992), ncols=len(handles),
                        handlelength=0.85, borderaxespad=0.35)
    if title:
        # Pull the legend heading back into the space of its invisible handle.
        legend.get_texts()[0].set_x(-8)


def timing_cluster(ax, position, values, color, marker, *, horizontal=False,
                   step=0.05, mean_offset=0.088, markersize=3.65):
    """Separate trials along the category axis, keeping their measured values."""
    trial_positions = [position + step * i for i in range(len(values))]
    mean_position = position - mean_offset
    mean, sd = values.mean(), values.std(ddof=1)
    trial_x, trial_y = (values, trial_positions) if horizontal else (trial_positions, values)
    mean_x, mean_y = (mean, mean_position) if horizontal else (mean_position, mean)
    err = {"xerr": sd} if horizontal else {"yerr": sd}
    ax.plot(trial_x, trial_y, linestyle="none", marker=marker, color=color,
            markerfacecolor="white", markeredgewidth=0.78, markersize=markersize,
            zorder=4)
    ax.errorbar(mean_x, mean_y, fmt=marker, color=color, markersize=5.0,
                capsize=2.35, elinewidth=0.93, capthick=0.82, zorder=5, **err)


def timing_groups(ax, data, workloads, key, series, value, *, spread=0.235,
                  step=0.05, mean_offset=0.088, markersize=3.65):
    for index, rows in enumerate(workloads):
        workload = data[data.rows == rows]
        for series_index, (series_id, _, color, marker) in enumerate(series):
            trials = workload[workload[key] == series_id].sort_values("trial")
            center = index + (series_index - (len(series) - 1) / 2) * 2 * spread
            timing_cluster(ax, center, trials[value].to_numpy(), color, marker,
                           step=step, mean_offset=mean_offset, markersize=markersize)


def transactions(data):
    fig, ax = canvas(2.25)
    style_axis(ax)
    timing_groups(ax, data, INSERT_ROWS, "mode", STRATEGIES, "elapsed_ms")
    log_axis(ax.yaxis, [10, 100, 1000, 10000], (4, 35000))
    ax.set_ylabel("Elapsed time (ms)")
    categories(ax, INSERT_ROWS)
    series_legend(fig, STRATEGIES)
    return fig


def journal_axis(ax, data, strategy, *, compact=False):
    style_axis(ax)
    subset = data[data.strategy == strategy]
    timing_groups(ax, subset, INSERT_ROWS, "journal_mode", JOURNALS, "total_ms",
                  step=0.054 if compact else 0.05,
                  markersize=3.1 if compact else 3.65)
    categories(ax, INSERT_ROWS)
    if strategy == "INDIVIDUAL":
        log_axis(ax.yaxis, [500, 2000, 10000], (300, 26000))
    else:
        ax.set_yticks([0, 20, 40, 60])
        ax.set_ylim(0, 60)


def journaling(data):
    height = 2.29
    fig = plt.figure(figsize=(FIGURE_WIDTH, height))
    panel_lefts = (0.83, 3.41)
    bottom = 0.49
    width = 2.16
    axis_height = 1.19
    for start, letter, (strategy, label, _, _) in zip(panel_lefts, ("a", "b"), STRATEGIES):
        ax = fig.add_axes([start / FIGURE_WIDTH, bottom / height,
                           width / FIGURE_WIDTH, axis_height / height])
        journal_axis(ax, data, strategy, compact=True)
        ax.set_xlabel("")
        suffix = " (log scale)" if strategy == "INDIVIDUAL" else ""
        ax.set_title(f"({letter}) {label}{suffix}", loc="left", pad=5, fontsize=9)
    fig.text(0.029, (bottom + axis_height / 2) / height, "Total time (ms)",
             rotation=90, va="center", ha="center", fontsize=9.3)
    fig.text(0.55, 0.034, "Inserted rows", ha="center", fontsize=9.3)
    series_legend(fig, JOURNALS, x=0.55)
    return fig


def journal_standalone(data, strategy, title):
    fig, ax = canvas(2.25, top=0.58)
    journal_axis(ax, data, strategy)
    ax.set_ylabel("Total time (ms)")
    suffix = " (log scale)" if strategy == "INDIVIDUAL" else ""
    ax.set_title(title + suffix, loc="left", pad=5, fontsize=9.5)
    series_legend(fig, JOURNALS, x=0.56)
    return fig


def concurrency(data):
    fig, ax = canvas(2.45, left=1.48, right=0.21)
    style_axis(ax, grid="x")
    ax.axhspan(0.5, 1.5, facecolor="#f5f7f8", zorder=0)
    for index, (scenario, _) in enumerate(PROBES):
        for offset, (journal, _, color, marker) in zip((-0.235, 0.235), JOURNALS):
            trials = data[(data.scenario == scenario) & (data.journal_mode == journal)]
            values = trials.sort_values("trial").elapsed_ms.to_numpy()
            timing_cluster(ax, index + offset, values, color, marker, horizontal=True,
                           step=0.105, mean_offset=0.114, markersize=3.15)
    ax.set_yticks(range(len(PROBES)), [label for _, label in PROBES])
    ax.set_ylim(2.58, -0.52)
    log_axis(ax.xaxis, [0.01, 0.1, 1, 10, 100, 1000], (0.009, 1800))
    ax.set_xlabel("Probe latency (ms, log scale)")
    series_legend(fig, JOURNALS, x=0.61)
    return fig


def physical(data, metric, ylabel, ticks, bounds, *, log=False):
    fig, ax = canvas(2.14)
    style_axis(ax)
    groups = data.set_index(["rows", "page_size"])
    offsets = (-0.20, 0.0, 0.20)
    for index, rows in enumerate(STORAGE_ROWS):
        for offset, (page, _, color, marker) in zip(offsets, PAGES):
            group = groups.loc[(rows, page)]
            ax.plot(index + offset, metric(group), marker=marker, linestyle="none",
                    color=color, markersize=5.25, zorder=4)
    categories(ax, STORAGE_ROWS)
    if log:
        log_axis(ax.yaxis, ticks, bounds)
    else:
        ax.set_yticks(ticks)
        ax.set_ylim(bounds)
    ax.set_ylabel(ylabel)
    series_legend(fig, PAGES, title="Page size")
    return fig


def reclamation(data):
    fig, ax = canvas(2.13, left=1.24, right=0.36, top=0.47)
    style_axis(ax, grid="x")
    row = data[(data.rows == 100000) & (data.page_size == 4096)].iloc[0]
    phases = ("populated", "deleted", "vacuumed")
    free = [row[f"{phase}_freelist"] * row.page_size / 1024 for phase in phases]
    total = [row[f"{phase}_bytes"] / 1024 for phase in phases]
    outside_freelist = [size - free_space for size, free_space in zip(total, free)]
    indices = list(range(len(phases)))
    ax.barh(indices, outside_freelist, height=0.51, color=BLUE, zorder=3)
    ax.barh(indices, free, left=outside_freelist, height=0.51, facecolor="#ecf0f3",
            edgecolor="#667682", hatch="///", linewidth=0.5, zorder=4)
    for index, size in enumerate(total):
        ax.annotate(f"{size:,.0f}", (size, index), xytext=(5, 0),
                    textcoords="offset points", va="center", color=INK, fontsize=8.7)
    ax.set_yticks(indices, ["Populated", "After deletion", "After VACUUM"])
    ax.set_ylim(2.53, -0.53)
    ax.set_xticks([0, 500, 1000, 1500, 2000], ["0", "500", "1,000", "1,500", "2,000"])
    ax.set_xlim(0, 2500)
    ax.set_xlabel("Database file size (KiB)")
    handles = [
        Patch(facecolor=BLUE, label="Outside freelist"),
        Patch(facecolor="#ecf0f3", edgecolor="#667682", hatch="///",
              linewidth=0.5, label="On freelist"),
    ]
    fig.legend(handles=handles, loc="upper center", bbox_to_anchor=(0.57, 0.986),
               ncols=2, borderaxespad=0.35, handlelength=1.5)
    return fig


def vacuum(data):
    fig, ax = canvas(2.29)
    style_axis(ax)
    timing_groups(ax, data, STORAGE_ROWS, "page_size", PAGES, "vacuum_ms",
                  spread=0.153, step=0.049, mean_offset=0.091, markersize=3.25)
    categories(ax, STORAGE_ROWS, "Initial rows")
    ax.set_yticks([0, 5, 10, 15, 20])
    ax.set_ylim(0, 21.4)
    ax.set_ylabel("VACUUM time (ms)")
    series_legend(fig, PAGES, title="Page size")
    return fig


def save(fig, path):
    fig.savefig(path.with_suffix(".pdf"), metadata={"CreationDate": None})
    fig.savefig(path.with_suffix(".png"), dpi=PNG_DPI)
    plt.close(fig)


def render_all(root, transactions_data, journal_data, concurrency_data, storage_data):
    directory = root / "figures"
    report_directory = directory / "report"
    report_directory.mkdir(parents=True, exist_ok=True)
    physical_data = storage_data[storage_data.trial == 1]
    with plt.rc_context(STYLE):
        charts = (
            ("01_transaction_batching", "fig01_transactions", lambda: transactions(transactions_data)),
            ("02_journaling_individual", None, lambda: journal_standalone(
                journal_data, "INDIVIDUAL", "Individual transactions")),
            ("02_journaling_batched", None, lambda: journal_standalone(
                journal_data, "BATCHED", "Batched transactions")),
            ("03_concurrency", "fig03_concurrency", lambda: concurrency(concurrency_data)),
            ("04_storage_efficiency", "fig04_storage", lambda: physical(
                physical_data, lambda row: row.populated_bytes / row.name[0],
                "Allocated bytes per row", [0, 20, 40, 60], (0, 72))),
            ("05_database_size", None, lambda: physical(
                physical_data, lambda row: row.populated_bytes / 1024,
                "File size (KiB, log scale)", [20, 100, 500, 2500], (14, 3600), log=True)),
            ("06_page_allocation", "page_allocation", lambda: physical(
                physical_data, lambda row: row.populated_pages,
                "Allocated pages (log scale)", [10, 100, 1000], (3, 3900), log=True)),
            ("07_vacuum_reclamation", "fig05_reclamation", lambda: reclamation(physical_data)),
            ("08_vacuum_runtime", "vacuum_runtime", lambda: vacuum(storage_data)),
        )
        for basename, report_name, draw in charts:
            path = directory / basename
            save(draw(), path)
            if report_name:
                for extension in (".pdf", ".png"):
                    copyfile(path.with_suffix(extension), report_directory / (report_name + extension))
        save(journaling(journal_data), report_directory / "fig02_journaling")


def write_figure_snippets(root: Path):
    report = root / "report"
    snippets = report / "figures"
    snippets.mkdir(parents=True, exist_ok=True)
    includes = []
    for basename, label, caption in REPORT:
        snippet = (
            "\\begin{figure}[htbp]\n"
            "\\centering\n"
            f"\\includegraphics[width=\\linewidth]{{figures/report/{basename}.pdf}}\n"
            f"\\caption{{{caption}}}\n"
            f"\\label{{{label}}}\n"
            "\\end{figure}\n"
        )
        (snippets / f"{basename}.tex").write_text(snippet, encoding="utf-8")
        includes.append(f"\\input{{report/figures/{basename}}}\n")
    (report / "figures.tex").write_text("".join(includes), encoding="utf-8")
