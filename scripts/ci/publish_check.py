#!/usr/bin/env python3
"""Publishes a text file as a completed check run on the current commit.

The check run carries the full text in its output, so results can be read through the Checks API even when job
logs and artifact blobs are not reachable. Requires GH_TOKEN with checks: write, GITHUB_REPOSITORY and GITHUB_SHA.

Usage: publish_check.py <check name> <conclusion: success|failure> <title> <summary file> <text file>
"""
import json
import os
import subprocess
import sys

MAX_TEXT = 65000  # Checks API limit for output.text is 65535 characters


def main():
    name, conclusion, title, summary_path, text_path = sys.argv[1:6]
    summary = open(summary_path, encoding='utf-8', errors='replace').read()[:MAX_TEXT]
    text = open(text_path, encoding='utf-8', errors='replace').read()
    if len(text) > MAX_TEXT:
        text = text[:MAX_TEXT - 200] + '\n... truncated: the full file is in the workflow artifacts\n'
    body = {
        'name': name,
        'head_sha': os.environ['GITHUB_SHA'],
        'status': 'completed',
        'conclusion': conclusion,
        'output': {'title': title, 'summary': summary or title, 'text': text},
    }
    repo = os.environ['GITHUB_REPOSITORY']
    proc = subprocess.run(['gh', 'api', f'repos/{repo}/check-runs', '--input', '-'],
                          input=json.dumps(body), text=True, capture_output=True)
    if proc.returncode != 0:
        print('::error title=publish-check::' + proc.stderr.strip()[:500])
        sys.exit(1)
    print('published check run "%s": %s' % (name, json.loads(proc.stdout).get('html_url', 'ok')))


if __name__ == '__main__':
    main()
