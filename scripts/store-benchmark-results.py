#!/usr/bin/env python3
"""
Stores JMH benchmark results in a SQLite database for historical tracking.
"""

import argparse
import json
import sqlite3
import sys
from datetime import datetime
from typing import List, Dict


def init_database(db_path: str):
    """Initialize the database schema if it doesn't exist."""
    conn = sqlite3.connect(db_path)
    cursor = conn.cursor()

    cursor.execute('''
        CREATE TABLE IF NOT EXISTS benchmark_runs (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            commit_sha TEXT NOT NULL,
            timestamp TEXT NOT NULL,
            jvm_version TEXT,
            branch TEXT
        )
    ''')

    cursor.execute('''
        CREATE TABLE IF NOT EXISTS benchmark_results (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            run_id INTEGER NOT NULL,
            benchmark_name TEXT NOT NULL,
            mode TEXT NOT NULL,
            score REAL NOT NULL,
            score_unit TEXT NOT NULL,
            score_error REAL,
            num_measurements INTEGER,
            FOREIGN KEY (run_id) REFERENCES benchmark_runs(id)
        )
    ''')

    cursor.execute('''
        CREATE INDEX IF NOT EXISTS idx_benchmark_name
        ON benchmark_results(benchmark_name)
    ''')

    cursor.execute('''
        CREATE INDEX IF NOT EXISTS idx_commit_sha
        ON benchmark_runs(commit_sha)
    ''')

    cursor.execute('''
        CREATE INDEX IF NOT EXISTS idx_timestamp
        ON benchmark_runs(timestamp)
    ''')

    conn.commit()
    conn.close()


def load_jmh_results(filepath: str) -> List[Dict]:
    """Load JMH benchmark results from JSON file."""
    try:
        with open(filepath, 'r') as f:
            data = json.load(f)
            return data if isinstance(data, list) else [data]
    except Exception as e:
        print(f"Error loading {filepath}: {e}", file=sys.stderr)
        sys.exit(1)


def get_jvm_version() -> str:
    """Get JVM version from system."""
    import subprocess
    try:
        result = subprocess.run(['java', '-version'],
                              capture_output=True,
                              text=True,
                              timeout=5)
        # Parse version from stderr (java -version outputs to stderr)
        version_line = result.stderr.split('\n')[0]
        return version_line
    except Exception:
        return "Unknown"


def store_results(db_path: str, results: List[Dict], commit_sha: str, branch: str = "main"):
    """Store benchmark results in the database."""
    conn = sqlite3.connect(db_path)
    cursor = conn.cursor()

    # Insert benchmark run
    timestamp = datetime.utcnow().isoformat()
    jvm_version = get_jvm_version()

    cursor.execute('''
        INSERT INTO benchmark_runs (commit_sha, timestamp, jvm_version, branch)
        VALUES (?, ?, ?, ?)
    ''', (commit_sha, timestamp, jvm_version, branch))

    run_id = cursor.lastrowid

    # Insert individual benchmark results
    for result in results:
        benchmark_name = result.get('benchmark', 'Unknown')
        mode = result.get('mode', 'avgt')

        primary_metric = result.get('primaryMetric', {})
        score = primary_metric.get('score', 0.0)
        score_unit = primary_metric.get('scoreUnit', 'ops/s')
        score_error = primary_metric.get('scoreError', 0.0)

        # Get number of measurements
        raw_data = primary_metric.get('rawData', [[]])
        num_measurements = len(raw_data[0]) if raw_data else 0

        cursor.execute('''
            INSERT INTO benchmark_results
            (run_id, benchmark_name, mode, score, score_unit, score_error, num_measurements)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        ''', (run_id, benchmark_name, mode, score, score_unit, score_error, num_measurements))

    conn.commit()
    conn.close()

    print(f"Stored {len(results)} benchmark results for commit {commit_sha}")


def main():
    parser = argparse.ArgumentParser(
        description='Store JMH benchmark results in SQLite database'
    )
    parser.add_argument('--results', required=True, help='Benchmark results JSON file')
    parser.add_argument('--commit', required=True, help='Git commit SHA')
    parser.add_argument('--database', required=True, help='SQLite database file')
    parser.add_argument('--branch', default='main', help='Git branch name')

    args = parser.parse_args()

    # Initialize database
    init_database(args.database)

    # Load results
    results = load_jmh_results(args.results)

    # Store results
    store_results(args.database, results, args.commit, args.branch)

    print(f"Successfully stored benchmark results in {args.database}")


if __name__ == '__main__':
    main()
