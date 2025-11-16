# Apache Pinot Documentation

Welcome to the Apache Pinot documentation! This directory contains comprehensive guides for all Pinot users.

## Documentation Index

### 🚀 Getting Started
- [Quick Start](getting-started/quickstart.md) - Get Pinot running in 5 minutes
- [Core Concepts](getting-started/concepts.md) - Understand Pinot's architecture
- [Installation Guide](getting-started/installation.md) - Install Pinot on various platforms

### 👨‍💻 For Developers
- [Development Setup](.docs/developer/getting-started.md) - Set up your development environment
- [Architecture Overview](.docs/architecture/README.md) - Understand the system design
- [Contributing Guide](../CONTRIBUTING.md) - How to contribute to Pinot
- [Testing Guide](developers/testing.md) - Writing and running tests

### 🔧 For Operators
- [Deployment Guide](operators/deployment.md) - Deploy Pinot in production
- [Configuration Reference](operators/configuration.md) - All configuration options
- [Monitoring & Metrics](operators/monitoring.md) - Monitor your Pinot cluster
- [Troubleshooting](operators/troubleshooting.md) - Common issues and solutions

### 👥 For Users
- [Querying Data](users/querying.md) - SQL query guide
- [Table Configuration](users/table-config.md) - Configure tables
- [Indexing Strategies](users/indexing.md) - Choose the right indexes
- [Best Practices](users/best-practices.md) - Optimize performance

### 📚 Reference
- [SQL Reference](reference/sql-reference.md) - Complete SQL syntax
- [API Reference](reference/api.md) - REST API documentation
- [Configuration Reference](reference/config-reference.md) - All config parameters
- [Metrics Reference](reference/metrics.md) - Available metrics

## Quick Links

- **Official Website**: [pinot.apache.org](https://pinot.apache.org)
- **External Docs**: [docs.pinot.apache.org](https://docs.pinot.apache.org)
- **Slack Community**: [apache-pinot.slack.com](https://apache-pinot.slack.com)
- **GitHub**: [github.com/apache/pinot](https://github.com/apache/pinot)
- **Mailing List**: dev@pinot.apache.org

## Documentation Structure

This documentation is organized by audience:

```
docs/
├── getting-started/       # New users start here
├── developers/            # For contributors and developers
├── operators/             # For cluster administrators
├── users/                 # For query and data users
└── reference/             # Complete reference material
```

## Architecture Documentation

For deep technical documentation on Pinot's architecture, see:

- [Architecture Overview](.docs/architecture/README.md)
- [Query Execution Flow](.docs/architecture/query-flow.md)
- [Data Ingestion Flow](.docs/architecture/ingestion-flow.md)
- [Architecture Decision Records](.docs/architecture/decisions/)

## Searching Documentation

**In this repository:**
```bash
# Search all markdown files
./scripts/doc-search.sh "your search term"

# Or use grep directly
grep -r "search term" docs/ --include="*.md"
```

**External documentation:**
Visit [docs.pinot.apache.org](https://docs.pinot.apache.org) for searchable, versioned documentation.

## Contributing to Documentation

Documentation improvements are always welcome! To contribute:

1. Edit the relevant markdown file
2. Preview locally (use any markdown viewer)
3. Submit a pull request
4. See [CONTRIBUTING.md](../CONTRIBUTING.md) for details

### Documentation Guidelines

- Use clear, concise language
- Include code examples
- Add links to related topics
- Test all commands and code snippets
- Follow the existing structure

## Getting Help

- **Questions**: Ask on [Slack](https://apache-pinot.slack.com) or the mailing list
- **Bugs**: Open an issue on [GitHub](https://github.com/apache/pinot/issues)
- **Security**: Email security@apache.org

## License

All documentation is licensed under the [Apache License 2.0](../LICENSE).
