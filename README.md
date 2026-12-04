# Java ATK Wrapper - JetBrains Fork

This is a JetBrains fork of the Java ATK Wrapper project. It is used in the IntelliJ Platform to integrate Java Swing accessibility with the Linux ATK / AT-SPI stack.

## Overview

Java ATK Wrapper is an implementation of ATK (Accessibility Toolkit) using JNI (Java Native Interface) technology. 
It converts Java Swing events into ATK events and sends these events to ATK-Bridge.

JAW consists of two main components:

- `wrapper/` — Java layer  
  Listens to Swing accessibility events and adapts JAAPI interfaces to ATK concepts.

- `jni/` — Native C layer
  Converts Java-side events into GLib/ATK signals and communicates with ATK-Bridge.

## Documentation

Additional documentation is available in the `docs/` directory:

- [`docs/architecture.md`](docs/architecture.md) — Architecture overview and design details
- [`docs/debugging.md`](docs/debugging.md) — Debugging guide and troubleshooting tips

## Install

### Dependencies (Ubuntu/Debian)
Before building, ensure all required build tools and C libraries are installed on your system. You can install them by running:

```bash
sudo apt install autoconf autoconf-archive libtool libgirepository1.0-dev libatk1.0-dev libatk-bridge2.0-dev libdbus-1-dev
```

### Build and install

Build from source with autotools:

On Oracle Linux 8, install the native build prerequisites first:

```bash
sudo dnf install dnf-plugins-core
sudo dnf config-manager --enable ol8_codeready_builder
sudo dnf install autoconf autoconf-archive automake libtool make gcc gcc-c++ \
  java-devel pkgconf-pkg-config atk-devel at-spi2-atk-devel \
  at-spi2-core-devel dbus-devel glib2-devel gobject-introspection-devel \
  xorg-x11-utils
```

1. Prepare configure scripts:
   - Git checkout: `./autogen.sh [--prefix=PATH] [JAVA_HOME=...] [JDK_SRC=...]`
   - Source tarball: `./configure [--prefix=PATH] [JAVA_HOME=...] [JDK_SRC=...]`
2. Build: `make`
3. Install: `make install`

Example:
```bash
./autogen.sh --prefix=/opt/gnome-2.0 JAVA_HOME=/usr/java
make
make install
```

### Tests

The project has four test suites. `make check` runs both unit test suites. The AT-SPI integration tests and the Orca
speech tests have separate targets because they require an X server and a session bus, which `tests/atspi/run.sh`
starts.

| Command | Suite | Requirements | Report |
|---|---|---|---|
| `make check` | Java unit tests, `wrapper/test/` | Java; any OS | `TEST-junit-*.xml` |
| | Native unit tests, `jni/tests/` | Linux, ATK, `libjvm.so` | `TEST-native-<program>.xml` |
| `make check-atspi` | AT-SPI integration tests, `tests/atspi/` | Linux; packages listed in `tests/atspi/run.sh` | `TEST-atspi.xml` |
| `make check-orca` | Orca speech tests, `tests/atspi/test_orca.py` | Same as `check-atspi`, plus `orca` | `TEST-atspi-orca.xml` |

Reports are written to `test-reports/` in the top build directory. `JUNIT_REPORTS_DIR=<dir>` overrides the location;
a relative path is resolved against the top build directory. `make check` and `make clean` delete only test reports
from that directory; other files are left in place.

#### Java unit tests

The Java unit tests cover the Java layer and use JUnit 5. They run headless and do not load `libatk-wrapper.so`: a
recording `NativeBridge` replaces the native calls, so no display or AT-SPI bus is required.

On the first run, `make check` downloads `junit-platform-console-standalone` from Maven Central to `test-lib/` and
verifies its SHA-256 checksum. The download requires `curl` and `sha256sum` (or `shasum`). Two variables control
where JUnit comes from:

- `JUNIT_CONSOLE_JAR=<path>` uses a local jar; nothing is downloaded:

  ```bash
  make check JUNIT_CONSOLE_JAR=/path/to/junit-platform-console-standalone-1.14.4.jar
  ```

- `MAVEN_REPOSITORY_URL=<url>` downloads the jar from a Maven mirror. The SHA-256 checksum is still verified.

`configure` reads `JUNIT_CONSOLE_JAR`, `MAVEN_REPOSITORY_URL` and `JUNIT_REPORTS_DIR` from the environment. They can
also be passed on the `make check` command line.

#### Native unit tests

Each native test program embeds a headless JVM, loads `libatk-wrapper.so` into it and verifies the ATK objects that
the native layer creates for Swing components (names, roles, states and parents) as the AT-SPI bridge reads them.
Calls between C and Java are real JNI calls. The AT-SPI bridge is not loaded, so no display or AT-SPI bus is
required.

- `configure` searches for `libjvm.so` in `JAVA_HOME/lib/server`. `JVM_LIBDIR=<dir>` specifies another directory.
- The test JVM always runs with `-Xcheck:jni`, so the tests also validate JNI usage in the native layer. A JNI check
  message fails the test that triggered it and is written to the log of that test. A message whose stack starts
  in a native method of the JDK comes from the native code of the JDK; it is reported and does not fail the test. With `make check JAW_TEST_JNI_WARNINGS=report`, every message is only
  reported.
- `JAW_TEST_JVM_OPTIONS` passes additional options to the test JVM.

#### Enabling and disabling the unit tests

| `configure` option | Java unit tests | Native unit tests |
|---|---|---|
| `--enable-java-tests=auto`, `--enable-native-tests=auto` (default) | Disabled with a warning if `JUNIT_CONSOLE_JAR` is not set and `curl` and `sha256sum` are not available to download JUnit | Disabled with a warning if Linux, ATK or `libjvm.so` is missing, as on macOS |
| `--enable-java-tests=yes`, `--enable-native-tests=yes` | `configure` fails in that case | `configure` fails in that case |
| `--disable-java-tests`, `--disable-native-tests` | Disabled, for example for an offline package build | Disabled |

`make check` prints `Skipping` for a disabled suite. A skipped suite has not passed.

#### Sanitizers

`configure --enable-sanitizers` builds the native library and the test programs with AddressSanitizer and
UndefinedBehaviorSanitizer. `make check` then fails on memory errors and undefined behavior in the native layer.
Leak detection is disabled because the JVM never frees much of its memory.

A sanitizer build is intended for testing only. Build it in a separate copy of the sources; do not install or
package the resulting library.

#### AT-SPI integration tests

The AT-SPI integration tests start a Swing application with the wrapper as its assistive technology and inspect it
through libatspi, as a screen reader does. They verify that the application and its window are registered on the
AT-SPI desktop and that window events are delivered over the bus. Their scope is limited to what the unit tests
cannot observe:

- wrapper startup in an application;
- real window and focus events;
- calls between the GLib thread and the EDT;
- delivery over D-Bus.

`tests/atspi/run.sh` starts a dedicated X server, session bus and window manager for each run, so the tests do not
use the desktop session. The required packages are listed in the script header. On Ubuntu:

```bash
sudo apt install xvfb xauth dbus at-spi2-core gir1.2-atspi-2.0 python3-gi python3-pytest openbox x11-utils
```

Run logs are written to `tests/atspi/logs/`.

#### Orca speech tests

The Orca speech tests start Orca alongside the test application of the AT-SPI tests, send key presses and read the
phrases Orca produces from its debug log; no audio is required. They require the `orca` package in addition to the
requirements of the AT-SPI tests. The log parser is written against Orca 3.36, 49 and 50.

Orca does not start while another Orca instance of the same user is running. `make check-orca` therefore fails at
startup if Orca is active in the desktop session.

Run logs are written to `tests/atspi/logs-orca/`. Behavior not covered by these tests must still be verified
manually with a screen reader.

## Upstream Project

This project is based on **Java ATK Wrapper** from the GNOME Project.

- **Original Repository**: https://gitlab.gnome.org/GNOME/java-atk-wrapper
- **Original Homepage**: https://wiki.gnome.org/Accessibility/JavaAtkWrapper
- **Original Bug Database**: https://gitlab.gnome.org/GNOME/java-atk-wrapper/issues/
- **Original Download Page**: https://download.gnome.org/sources/java-atk-wrapper

### Original Authors and Maintainers

- Ke Wang (ke.wang@sun.com)
- Li Yuan (lee.yuan@oracle.com)
- Magdalen Berns (m.berns@thismagpie.com)
- Samuel Thibault (samuel.thibault@ens-lyon.org) - Current upstream maintainer
- Giuseppe Capaldo (giuseppecapaldo93@gmail.com)

Contains inspiration and possibly a little code from java-access-bridge, written by Bill Haneman and Louise Miller.

## JetBrains Fork Notes

This repository is a JetBrains-maintained fork for IntelliJ Platform usage.

Notable fork-specific changes are documented in: [`docs/fork-notes.md`](docs/fork-notes.md).

## License

This project is licensed under the
**GNU Lesser General Public License v2.1 (LGPL-2.1)**.

See [COPYING.LESSER](COPYING.LESSER) for the full license text.

## Contributing

This is an internal JetBrains fork.

For upstream contributions, please visit:
https://gitlab.gnome.org/GNOME/java-atk-wrapper
