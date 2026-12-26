#!/usr/bin/env python3
"""Publishes the important part of a log file as GitHub error annotations.

Used so failures can be diagnosed from the check-run API without downloading job logs.
Usage: annotate-log.py <file> [title] [max_lines]
"""
import re
import sys

path = sys.argv[1]
title = sys.argv[2] if len(sys.argv) > 2 else 'log'
max_lines = int(sys.argv[3]) if len(sys.argv) > 3 else 400
lines = open(path, encoding='utf-8', errors='replace').read().splitlines()
# Keep Maven errors with their context, plus the tail of the log.
keep = set(range(max(0, len(lines) - 60), len(lines)))
for i, line in enumerate(lines):
    if re.search(r'\[ERROR\]|ERROR\]|FAIL|Tests run:.*Fail|BUILD (SUCCESS|FAILURE)|Exception', line):
        keep.update(range(max(0, i - 2), min(len(lines), i + 6)))
selected = [lines[i][:400] for i in sorted(keep)][-max_lines:]
text = '\n'.join(selected)


def esc(t):
    return t.replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')


for n, start in enumerate(range(0, len(text), 2800)):
    print('::error title=%s-%d::%s' % (title, n, esc(text[start:start + 2800])))
