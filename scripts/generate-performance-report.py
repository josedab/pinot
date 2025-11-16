#!/usr/bin/env python3
"""
Generates an HTML performance report from the benchmark database.
"""

import argparse
import sqlite3
import sys
from typing import List, Dict, Tuple
from datetime import datetime, timedelta


HTML_TEMPLATE = """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Apache Pinot - Performance Benchmarks</title>
    <style>
        body {{
            font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Oxygen, Ubuntu, Cantarell, sans-serif;
            margin: 0;
            padding: 20px;
            background: #f5f5f5;
        }}
        .container {{
            max-width: 1200px;
            margin: 0 auto;
            background: white;
            padding: 30px;
            border-radius: 8px;
            box-shadow: 0 2px 4px rgba(0,0,0,0.1);
        }}
        h1 {{
            color: #333;
            border-bottom: 3px solid #0066cc;
            padding-bottom: 10px;
        }}
        h2 {{
            color: #555;
            margin-top: 30px;
        }}
        .summary {{
            display: grid;
            grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
            gap: 20px;
            margin: 20px 0;
        }}
        .stat-card {{
            background: #f8f9fa;
            padding: 20px;
            border-radius: 6px;
            border-left: 4px solid #0066cc;
        }}
        .stat-card h3 {{
            margin: 0 0 10px 0;
            color: #666;
            font-size: 14px;
            text-transform: uppercase;
        }}
        .stat-card .value {{
            font-size: 32px;
            font-weight: bold;
            color: #333;
        }}
        table {{
            width: 100%;
            border-collapse: collapse;
            margin: 20px 0;
        }}
        th, td {{
            text-align: left;
            padding: 12px;
            border-bottom: 1px solid #ddd;
        }}
        th {{
            background: #f8f9fa;
            font-weight: 600;
            color: #555;
        }}
        tr:hover {{
            background: #f8f9fa;
        }}
        .trend {{
            font-weight: bold;
        }}
        .trend.up {{
            color: #dc3545;
        }}
        .trend.down {{
            color: #28a745;
        }}
        .trend.stable {{
            color: #6c757d;
        }}
        footer {{
            margin-top: 40px;
            padding-top: 20px;
            border-top: 1px solid #ddd;
            color: #666;
            font-size: 14px;
        }}
    </style>
</head>
<body>
    <div class="container">
        <h1>📊 Apache Pinot Performance Benchmarks</h1>

        <div class="summary">
            <div class="stat-card">
                <h3>Total Benchmarks</h3>
                <div class="value">{total_benchmarks}</div>
            </div>
            <div class="stat-card">
                <h3>Total Runs</h3>
                <div class="value">{total_runs}</div>
            </div>
            <div class="stat-card">
                <h3>Last Run</h3>
                <div class="value" style="font-size: 16px;">{last_run_date}</div>
            </div>
            <div class="stat-card">
                <h3>Tracking Since</h3>
                <div class="value" style="font-size: 16px;">{first_run_date}</div>
            </div>
        </div>

        <h2>Recent Benchmark Results</h2>
        <table>
            <thead>
                <tr>
                    <th>Benchmark</th>
                    <th>Latest Score</th>
                    <th>7-Day Trend</th>
                    <th>30-Day Trend</th>
                </tr>
            </thead>
            <tbody>
                {benchmark_rows}
            </tbody>
        </table>

        <h2>Recent Runs</h2>
        <table>
            <thead>
                <tr>
                    <th>Date</th>
                    <th>Commit</th>
                    <th>Branch</th>
                    <th>Benchmarks</th>
                </tr>
            </thead>
            <tbody>
                {run_rows}
            </tbody>
        </table>

        <footer>
            <p>Generated on {generation_time}</p>
            <p>Apache Pinot Performance Regression Detection System</p>
        </footer>
    </div>
</body>
</html>
"""


def get_summary_stats(conn: sqlite3.Connection) -> Dict:
    """Get summary statistics from the database."""
    cursor = conn.cursor()

    # Total benchmarks
    cursor.execute('SELECT COUNT(DISTINCT benchmark_name) FROM benchmark_results')
    total_benchmarks = cursor.fetchone()[0]

    # Total runs
    cursor.execute('SELECT COUNT(*) FROM benchmark_runs')
    total_runs = cursor.fetchone()[0]

    # Last run date
    cursor.execute('SELECT timestamp FROM benchmark_runs ORDER BY timestamp DESC LIMIT 1')
    last_run = cursor.fetchone()
    last_run_date = last_run[0] if last_run else "N/A"

    # First run date
    cursor.execute('SELECT timestamp FROM benchmark_runs ORDER BY timestamp ASC LIMIT 1')
    first_run = cursor.fetchone()
    first_run_date = first_run[0] if first_run else "N/A"

    return {
        'total_benchmarks': total_benchmarks,
        'total_runs': total_runs,
        'last_run_date': last_run_date.split('T')[0] if last_run_date != "N/A" else "N/A",
        'first_run_date': first_run_date.split('T')[0] if first_run_date != "N/A" else "N/A"
    }


def get_benchmark_trends(conn: sqlite3.Connection) -> List[Dict]:
    """Get trend information for each benchmark."""
    cursor = conn.cursor()

    # Get unique benchmarks
    cursor.execute('SELECT DISTINCT benchmark_name FROM benchmark_results')
    benchmarks = [row[0] for row in cursor.fetchall()]

    results = []

    for benchmark_name in benchmarks:
        # Get latest score
        cursor.execute('''
            SELECT br.score, br.score_unit, brun.timestamp
            FROM benchmark_results br
            JOIN benchmark_runs brun ON br.run_id = brun.id
            WHERE br.benchmark_name = ?
            ORDER BY brun.timestamp DESC
            LIMIT 1
        ''', (benchmark_name,))

        latest = cursor.fetchone()
        if not latest:
            continue

        latest_score, unit, latest_timestamp = latest

        # Get 7-day trend
        seven_days_ago = (datetime.fromisoformat(latest_timestamp) - timedelta(days=7)).isoformat()
        cursor.execute('''
            SELECT br.score
            FROM benchmark_results br
            JOIN benchmark_runs brun ON br.run_id = brun.id
            WHERE br.benchmark_name = ?
            AND brun.timestamp >= ?
            ORDER BY brun.timestamp ASC
            LIMIT 1
        ''', (benchmark_name, seven_days_ago))

        week_ago = cursor.fetchone()
        week_trend = calculate_trend(week_ago[0] if week_ago else None, latest_score)

        # Get 30-day trend
        thirty_days_ago = (datetime.fromisoformat(latest_timestamp) - timedelta(days=30)).isoformat()
        cursor.execute('''
            SELECT br.score
            FROM benchmark_results br
            JOIN benchmark_runs brun ON br.run_id = brun.id
            WHERE br.benchmark_name = ?
            AND brun.timestamp >= ?
            ORDER BY brun.timestamp ASC
            LIMIT 1
        ''', (benchmark_name, thirty_days_ago))

        month_ago = cursor.fetchone()
        month_trend = calculate_trend(month_ago[0] if month_ago else None, latest_score)

        results.append({
            'name': benchmark_name,
            'latest_score': f"{latest_score:.2f} {unit}",
            'week_trend': week_trend,
            'month_trend': month_trend
        })

    return results


def calculate_trend(old_score: float, new_score: float) -> Tuple[str, str]:
    """Calculate trend direction and percentage."""
    if old_score is None:
        return "N/A", "stable"

    if old_score == 0:
        return "N/A", "stable"

    percent_change = ((new_score - old_score) / old_score) * 100.0

    if abs(percent_change) < 5:
        direction = "stable"
        symbol = "→"
    elif percent_change > 0:
        direction = "up"
        symbol = "↑"
    else:
        direction = "down"
        symbol = "↓"

    return f"{symbol} {abs(percent_change):.1f}%", direction


def get_recent_runs(conn: sqlite3.Connection, limit: int = 10) -> List[Dict]:
    """Get recent benchmark runs."""
    cursor = conn.cursor()

    cursor.execute('''
        SELECT
            brun.timestamp,
            brun.commit_sha,
            brun.branch,
            COUNT(br.id) as num_benchmarks
        FROM benchmark_runs brun
        LEFT JOIN benchmark_results br ON brun.id = br.run_id
        GROUP BY brun.id
        ORDER BY brun.timestamp DESC
        LIMIT ?
    ''', (limit,))

    runs = []
    for row in cursor.fetchall():
        timestamp, commit_sha, branch, num_benchmarks = row
        runs.append({
            'date': timestamp.split('T')[0],
            'commit': commit_sha[:8],
            'branch': branch,
            'num_benchmarks': num_benchmarks
        })

    return runs


def generate_html(db_path: str, output_file: str):
    """Generate HTML report from database."""
    conn = sqlite3.connect(db_path)

    # Get summary stats
    stats = get_summary_stats(conn)

    # Get benchmark trends
    trends = get_benchmark_trends(conn)

    # Generate benchmark rows
    benchmark_rows = []
    for trend in trends[:50]:  # Limit to top 50
        short_name = trend['name'].split('.')[-1]
        week_text, week_class = trend['week_trend']
        month_text, month_class = trend['month_trend']

        row = f"""
        <tr>
            <td>{short_name}</td>
            <td>{trend['latest_score']}</td>
            <td><span class="trend {week_class}">{week_text}</span></td>
            <td><span class="trend {month_class}">{month_text}</span></td>
        </tr>
        """
        benchmark_rows.append(row)

    # Get recent runs
    runs = get_recent_runs(conn)

    # Generate run rows
    run_rows = []
    for run in runs:
        row = f"""
        <tr>
            <td>{run['date']}</td>
            <td><code>{run['commit']}</code></td>
            <td>{run['branch']}</td>
            <td>{run['num_benchmarks']}</td>
        </tr>
        """
        run_rows.append(row)

    # Generate HTML
    html = HTML_TEMPLATE.format(
        total_benchmarks=stats['total_benchmarks'],
        total_runs=stats['total_runs'],
        last_run_date=stats['last_run_date'],
        first_run_date=stats['first_run_date'],
        benchmark_rows=''.join(benchmark_rows),
        run_rows=''.join(run_rows),
        generation_time=datetime.utcnow().strftime('%Y-%m-%d %H:%M:%S UTC')
    )

    # Write to file
    with open(output_file, 'w') as f:
        f.write(html)

    conn.close()
    print(f"HTML report generated: {output_file}")


def main():
    parser = argparse.ArgumentParser(
        description='Generate HTML performance report from benchmark database'
    )
    parser.add_argument('--database', required=True, help='SQLite database file')
    parser.add_argument('--output', required=True, help='Output HTML file')

    args = parser.parse_args()

    generate_html(args.database, args.output)


if __name__ == '__main__':
    main()
