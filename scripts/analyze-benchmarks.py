#!/usr/bin/env python3
"""
Analyzes JMH benchmark results and compares them against a baseline.
Generates a markdown report suitable for GitHub PR comments.
"""

import argparse
import json
import sys
from typing import List, Dict, Tuple
from dataclasses import dataclass
from enum import Enum
import statistics


class Severity(Enum):
    """Severity levels for performance changes."""
    IMPROVEMENT = "improvement"
    NONE = "none"
    MINOR = "minor"
    WARNING = "warning"
    CRITICAL = "critical"


@dataclass
class BenchmarkComparison:
    """Represents a comparison between current and baseline benchmark."""
    name: str
    current_score: float
    baseline_score: float
    current_error: float
    baseline_error: float
    unit: str
    percent_change: float
    severity: Severity
    p_value: float = 0.0


def load_jmh_results(filepath: str) -> List[Dict]:
    """Load JMH benchmark results from JSON file."""
    try:
        with open(filepath, 'r') as f:
            data = json.load(f)
            return data if isinstance(data, list) else [data]
    except Exception as e:
        print(f"Error loading {filepath}: {e}", file=sys.stderr)
        sys.exit(1)


def parse_benchmark_name(benchmark: Dict) -> str:
    """Extract benchmark name from JMH result."""
    return benchmark.get('benchmark', 'Unknown')


def get_score(benchmark: Dict) -> Tuple[float, float]:
    """Extract score and error from JMH result."""
    primary_metric = benchmark.get('primaryMetric', {})
    score = primary_metric.get('score', 0.0)

    # Get error margin - JMH provides scoreError or we can estimate from scorePercentiles
    error = primary_metric.get('scoreError', 0.0)

    # If no error provided, estimate from percentiles
    if error == 0.0:
        percentiles = primary_metric.get('scorePercentiles', {})
        if '50.0' in percentiles and '99.0' in percentiles:
            error = (percentiles['99.0'] - percentiles['50.0']) / 2.0

    return score, error


def get_unit(benchmark: Dict) -> str:
    """Extract unit from JMH result."""
    primary_metric = benchmark.get('primaryMetric', {})
    return primary_metric.get('scoreUnit', 'ops/s')


def calculate_severity(percent_change: float, is_significant: bool = True) -> Severity:
    """Determine severity based on percentage change."""
    if not is_significant:
        return Severity.NONE

    abs_change = abs(percent_change)

    # Negative change means improvement (faster)
    if percent_change < 0:
        return Severity.IMPROVEMENT

    # Positive change means regression (slower)
    if abs_change < 10.0:
        return Severity.MINOR
    elif abs_change < 20.0:
        return Severity.WARNING
    else:
        return Severity.CRITICAL


def compare_benchmarks(current: List[Dict], baseline: List[Dict]) -> List[BenchmarkComparison]:
    """Compare current benchmarks against baseline."""
    # Create lookup map for baseline results
    baseline_map = {parse_benchmark_name(b): b for b in baseline}

    comparisons = []

    for curr_bench in current:
        name = parse_benchmark_name(curr_bench)

        if name not in baseline_map:
            print(f"Warning: No baseline found for {name}", file=sys.stderr)
            continue

        base_bench = baseline_map[name]

        curr_score, curr_error = get_score(curr_bench)
        base_score, base_error = get_score(base_bench)
        unit = get_unit(curr_bench)

        # Avoid division by zero
        if base_score == 0:
            print(f"Warning: Baseline score is 0 for {name}", file=sys.stderr)
            continue

        percent_change = ((curr_score - base_score) / base_score) * 100.0

        # Simple significance test: check if confidence intervals overlap
        # A more sophisticated approach would use t-test
        is_significant = abs(curr_score - base_score) > (curr_error + base_error)

        severity = calculate_severity(percent_change, is_significant)

        comparisons.append(BenchmarkComparison(
            name=name,
            current_score=curr_score,
            baseline_score=base_score,
            current_error=curr_error,
            baseline_error=base_error,
            unit=unit,
            percent_change=percent_change,
            severity=severity
        ))

    return comparisons


def format_score(score: float, error: float, unit: str) -> str:
    """Format score with error margin."""
    if score >= 1000:
        return f"{score:,.1f} ± {error:.1f} {unit}"
    elif score >= 1:
        return f"{score:.2f} ± {error:.2f} {unit}"
    else:
        return f"{score:.4f} ± {error:.4f} {unit}"


def get_status_emoji(severity: Severity) -> str:
    """Get emoji for severity level."""
    emoji_map = {
        Severity.IMPROVEMENT: "🚀",
        Severity.NONE: "✅",
        Severity.MINOR: "✅",
        Severity.WARNING: "⚠️",
        Severity.CRITICAL: "❌"
    }
    return emoji_map.get(severity, "❓")


def generate_markdown_report(comparisons: List[BenchmarkComparison], output_file: str):
    """Generate markdown report from comparisons."""

    # Count by severity
    counts = {
        'improvement': len([c for c in comparisons if c.severity == Severity.IMPROVEMENT]),
        'passed': len([c for c in comparisons if c.severity in [Severity.NONE, Severity.MINOR]]),
        'warning': len([c for c in comparisons if c.severity == Severity.WARNING]),
        'critical': len([c for c in comparisons if c.severity == Severity.CRITICAL])
    }

    # Generate report
    lines = [
        "## 📊 Performance Benchmark Results",
        "",
        "### Summary",
        "",
    ]

    if counts['improvement'] > 0:
        lines.append(f"- 🚀 {counts['improvement']} benchmark{'s' if counts['improvement'] != 1 else ''} improved")

    lines.append(f"- ✅ {counts['passed']} benchmark{'s' if counts['passed'] != 1 else ''} passed")

    if counts['warning'] > 0:
        lines.append(f"- ⚠️ {counts['warning']} benchmark{'s' if counts['warning'] != 1 else ''} show warning")

    if counts['critical'] > 0:
        lines.append(f"- ❌ {counts['critical']} critical regression{'s' if counts['critical'] != 1 else ''}")

    lines.extend([
        "",
        "### Detailed Results",
        "",
        "| Benchmark | Current | Baseline | Change | Status |",
        "|-----------|---------|----------|--------|--------|"
    ])

    # Sort: critical first, then warnings, then others
    sorted_comparisons = sorted(
        comparisons,
        key=lambda c: (c.severity.value, -abs(c.percent_change))
    )

    for comp in sorted_comparisons:
        emoji = get_status_emoji(comp.severity)
        current_fmt = format_score(comp.current_score, comp.current_error, comp.unit)
        baseline_fmt = format_score(comp.baseline_score, comp.baseline_error, comp.unit)

        change_sign = "+" if comp.percent_change > 0 else ""
        change_str = f"{change_sign}{comp.percent_change:.1f}%"

        # Shorten benchmark name for readability
        short_name = comp.name.split('.')[-1] if '.' in comp.name else comp.name

        lines.append(
            f"| {short_name} | {current_fmt} | {baseline_fmt} | {change_str} | {emoji} |"
        )

    # Add warnings section if any
    warnings = [c for c in comparisons if c.severity == Severity.WARNING]
    criticals = [c for c in comparisons if c.severity == Severity.CRITICAL]

    if warnings or criticals:
        lines.extend(["", "### ⚠️ Attention Required", ""])

        for comp in criticals:
            lines.append(
                f"❌ **{comp.name}** showed {comp.percent_change:.1f}% regression "
                f"(CRITICAL - exceeds 20% threshold)"
            )

        for comp in warnings:
            lines.append(
                f"⚠️ **{comp.name}** showed {comp.percent_change:.1f}% regression "
                f"(WARNING - exceeds 10% threshold)"
            )

    # Add improvements section if any
    improvements = [c for c in comparisons if c.severity == Severity.IMPROVEMENT]
    if improvements:
        lines.extend(["", "### 🚀 Performance Improvements", ""])
        for comp in improvements:
            lines.append(
                f"🚀 **{comp.name}** improved by {abs(comp.percent_change):.1f}%"
            )

    # Check for critical regressions
    if counts['critical'] > 0:
        lines.extend([
            "",
            "---",
            "",
            "**CRITICAL REGRESSION DETECTED** - This PR introduces significant performance degradation.",
            "Please review the changes or provide justification for the performance impact."
        ])

    # Write to file
    with open(output_file, 'w') as f:
        f.write('\n'.join(lines))

    print(f"Report written to {output_file}")

    # Return exit code based on severity
    return 1 if counts['critical'] > 0 else 0


def main():
    parser = argparse.ArgumentParser(
        description='Analyze JMH benchmark results and compare against baseline'
    )
    parser.add_argument('--current', required=True, help='Current benchmark results (JSON)')
    parser.add_argument('--baseline', required=True, help='Baseline benchmark results (JSON)')
    parser.add_argument('--output', required=True, help='Output markdown file')

    args = parser.parse_args()

    # Load results
    current_results = load_jmh_results(args.current)
    baseline_results = load_jmh_results(args.baseline)

    print(f"Loaded {len(current_results)} current benchmarks")
    print(f"Loaded {len(baseline_results)} baseline benchmarks")

    # Compare
    comparisons = compare_benchmarks(current_results, baseline_results)

    print(f"Compared {len(comparisons)} benchmarks")

    # Generate report
    exit_code = generate_markdown_report(comparisons, args.output)

    sys.exit(exit_code)


if __name__ == '__main__':
    main()
