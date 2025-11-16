#!/usr/bin/env python3
"""
Detects performance regressions by comparing the latest benchmark run
against historical baseline.
"""

import argparse
import sqlite3
import sys
from typing import List, Tuple, Optional
from dataclasses import dataclass


@dataclass
class RegressionResult:
    """Represents a detected regression."""
    benchmark_name: str
    current_score: float
    baseline_score: float
    percent_change: float
    is_regression: bool


def get_latest_run_id(conn: sqlite3.Connection, branch: str = "main") -> Optional[int]:
    """Get the ID of the most recent benchmark run."""
    cursor = conn.cursor()
    cursor.execute('''
        SELECT id FROM benchmark_runs
        WHERE branch = ?
        ORDER BY timestamp DESC
        LIMIT 1
    ''', (branch,))

    result = cursor.fetchone()
    return result[0] if result else None


def get_baseline_run_id(conn: sqlite3.Connection, latest_run_id: int,
                        lookback_days: int = 7) -> Optional[int]:
    """Get a baseline run ID from approximately N days ago."""
    cursor = conn.cursor()

    # Get timestamp of latest run
    cursor.execute('''
        SELECT timestamp FROM benchmark_runs WHERE id = ?
    ''', (latest_run_id,))

    latest_timestamp = cursor.fetchone()[0]

    # Find a run from approximately lookback_days ago
    cursor.execute('''
        SELECT id FROM benchmark_runs
        WHERE datetime(timestamp) < datetime(?, '-' || ? || ' days')
        AND id != ?
        ORDER BY timestamp DESC
        LIMIT 1
    ''', (latest_timestamp, lookback_days, latest_run_id))

    result = cursor.fetchone()
    return result[0] if result else None


def compare_runs(conn: sqlite3.Connection, current_run_id: int,
                 baseline_run_id: int, threshold: float) -> List[RegressionResult]:
    """Compare two benchmark runs and detect regressions."""
    cursor = conn.cursor()

    # Get current run results
    cursor.execute('''
        SELECT benchmark_name, score, score_unit
        FROM benchmark_results
        WHERE run_id = ?
    ''', (current_run_id,))

    current_results = {row[0]: (row[1], row[2]) for row in cursor.fetchall()}

    # Get baseline results
    cursor.execute('''
        SELECT benchmark_name, score, score_unit
        FROM benchmark_results
        WHERE run_id = ?
    ''', (baseline_run_id,))

    baseline_results = {row[0]: (row[1], row[2]) for row in cursor.fetchall()}

    # Compare
    regressions = []

    for benchmark_name, (current_score, unit) in current_results.items():
        if benchmark_name not in baseline_results:
            continue

        baseline_score, _ = baseline_results[benchmark_name]

        if baseline_score == 0:
            continue

        percent_change = ((current_score - baseline_score) / baseline_score) * 100.0

        # Positive change means regression (slower/worse)
        is_regression = percent_change > threshold * 100.0

        if is_regression or abs(percent_change) > threshold * 100.0:
            regressions.append(RegressionResult(
                benchmark_name=benchmark_name,
                current_score=current_score,
                baseline_score=baseline_score,
                percent_change=percent_change,
                is_regression=is_regression
            ))

    return regressions


def format_regressions(regressions: List[RegressionResult], output_file: str):
    """Format regressions as text report."""
    lines = ["Performance Regression Report", "=" * 50, ""]

    if not regressions:
        lines.append("No significant regressions detected.")
    else:
        # Separate regressions and improvements
        actual_regressions = [r for r in regressions if r.is_regression]
        improvements = [r for r in regressions if not r.is_regression]

        if actual_regressions:
            lines.extend([
                f"REGRESSIONS DETECTED: {len(actual_regressions)}",
                ""
            ])

            for reg in sorted(actual_regressions, key=lambda r: -r.percent_change):
                lines.append(
                    f"❌ {reg.benchmark_name}: {reg.percent_change:+.1f}% "
                    f"({reg.baseline_score:.2f} → {reg.current_score:.2f})"
                )

            lines.append("")

        if improvements:
            lines.extend([
                f"IMPROVEMENTS: {len(improvements)}",
                ""
            ])

            for imp in sorted(improvements, key=lambda r: r.percent_change):
                lines.append(
                    f"✅ {imp.benchmark_name}: {imp.percent_change:+.1f}% "
                    f"({imp.baseline_score:.2f} → {imp.current_score:.2f})"
                )

    with open(output_file, 'w') as f:
        f.write('\n'.join(lines))

    print(f"Regression report written to {output_file}")

    # Return exit code
    has_regressions = any(r.is_regression for r in regressions)
    return 1 if has_regressions else 0


def main():
    parser = argparse.ArgumentParser(
        description='Detect performance regressions from benchmark database'
    )
    parser.add_argument('--database', required=True, help='SQLite database file')
    parser.add_argument('--threshold', type=float, default=0.10,
                       help='Regression threshold (default: 0.10 = 10%%)')
    parser.add_argument('--output', required=True, help='Output text file')
    parser.add_argument('--lookback-days', type=int, default=7,
                       help='Days to look back for baseline (default: 7)')
    parser.add_argument('--branch', default='main', help='Branch to analyze')

    args = parser.parse_args()

    # Connect to database
    try:
        conn = sqlite3.connect(args.database)
    except Exception as e:
        print(f"Error connecting to database: {e}", file=sys.stderr)
        sys.exit(1)

    # Get latest run
    latest_run_id = get_latest_run_id(conn, args.branch)
    if not latest_run_id:
        print(f"No benchmark runs found for branch {args.branch}", file=sys.stderr)
        sys.exit(1)

    # Get baseline run
    baseline_run_id = get_baseline_run_id(conn, latest_run_id, args.lookback_days)
    if not baseline_run_id:
        print(f"No baseline run found (looking back {args.lookback_days} days)",
              file=sys.stderr)
        sys.exit(1)

    print(f"Comparing run {latest_run_id} against baseline {baseline_run_id}")

    # Compare runs
    regressions = compare_runs(conn, latest_run_id, baseline_run_id, args.threshold)

    print(f"Found {len(regressions)} significant changes")

    # Format and save
    exit_code = format_regressions(regressions, args.output)

    conn.close()
    sys.exit(exit_code)


if __name__ == '__main__':
    main()
