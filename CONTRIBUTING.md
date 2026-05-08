# Contributing to Android Proxy Manager

Thank you for your interest in contributing! This document outlines the process for contributing to this project.

## Code of Conduct

By participating, you agree to uphold a respectful and inclusive environment. Be kind, constructive, and professional in all interactions.

## Getting Started

1. **Fork** the repository and clone your fork.
2. Create a new branch from `main`:
   ```bash
   git checkout -b feat/your-feature-name
   ```
3. Make your changes following the guidelines below.
4. Push and open a **Pull Request** against `main`.

## Development Setup

### Requirements
- Android Studio Hedgehog or later
- Android SDK 26+
- A rooted Android device or emulator with Magisk
- Java 17+

### Build
```bash
cd app
./gradlew assembleDebug
```

### Install Magisk Module (for testing)
```bash
adb push magisk-module/ /sdcard/
# Then install via Magisk app
```

## Contribution Guidelines

### Branches
| Prefix | Purpose |
|--------|---------|
| `feat/` | New features |
| `fix/` | Bug fixes |
| `refactor/` | Code refactoring |
| `docs/` | Documentation only |
| `chore/` | Build, CI, tooling |

### Commit Messages
Follow [Conventional Commits](https://www.conventionalcommits.org/):
```
feat(proxy): add per-app proxy toggle
fix(magisk): handle missing iptables on some ROMs
docs: update README with CLI examples
```

### Code Style
- Kotlin: follow [Android Kotlin Style Guide](https://developer.android.com/kotlin/style-guide)
- Shell scripts: POSIX-compatible where possible; use `#!/system/bin/sh` for Magisk scripts
- No hardcoded strings — use `strings.xml`

### Pull Request Checklist
- [ ] Code builds without warnings (`./gradlew build`)
- [ ] New features include relevant tests
- [ ] Documentation updated if needed
- [ ] No sensitive data (keys, credentials) committed
- [ ] PR description explains **what** and **why**

## Reporting Bugs

Open an issue with:
- Android version & ROM
- Magisk version
- Steps to reproduce
- Expected vs actual behavior
- Logcat output (if applicable)

## Feature Requests

Open an issue with the `enhancement` label. Describe the use case and why it benefits users.

## License

By contributing, you agree that your contributions will be licensed under the [MIT License](LICENSE).
