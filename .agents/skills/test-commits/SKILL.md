---
name: test-commits
description: >-
  Put a change and its tests into two separate commits: first the fix or the change, then the tests. Use whenever
  a change that comes with tests is committed or split into commits, or tests are committed, together with
  git-commit.
---

# Test commits

A change and its tests are two commits, in this order:

1. The fix or the change.
2. The tests.

Never put them into one commit, and never commit the tests first. `git-commit` gives the rules of a commit message;
this skill says what goes into which commit. Commit only when the user asks.

## What goes where

| Commit | What it holds |
|---|---|
| The change | The code of the wrapper, `wrapper/org/GNOME/Accessibility/` and `jni/src/`, with its build rules and the documentation of its behavior |
| The tests | Everything that exists only for the tests: the tests in `wrapper/test/`, `jni/tests/` and `tests/atspi/`, their fixtures, their harness and the test application, their build rules, their documentation and the skills that describe them |

- An existing test that the change makes fail is updated in the commit of the tests as well. It fails between the
  two commits; do not move it into the commit of the change to avoid that.
- The tests come after the change they cover, not always directly: one commit of tests can cover several commits of
  a ticket.
- The tests can be more than one commit, for example one per layer. A commit of tests never holds a part of the
  change.
- A change without tests is one commit. Tests for a change that is already committed are a commit of tests alone.

## The messages

Both commits have the ticket of the change in the subject, see `git-commit`.

- The body of a commit of tests starts with `A test commit for <sha>.`, with the short hash of the commit of the
  change. It names the tests that protect the change, the job of each as `testing` defines it, and what stays
  untested.
- The body of the commit of the change explains the change. It does not list the tests, which do not exist at
  that commit. If no automated test covers the change, it says so and why.

## How to commit

- Commit the change first: the body of the commit of tests needs its hash.
- Stage by path, never the whole working tree at once: the files of the change for the first commit, the files of
  the tests for the second.
- `testing` asks for a run of the new tests against the code without the fix. With two commits that code is the
  parent of the commit of the change, `<change>^`.
