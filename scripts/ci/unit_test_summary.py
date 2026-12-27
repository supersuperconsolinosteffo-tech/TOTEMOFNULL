#!/usr/bin/env python3
"""Summarizes Surefire XML reports: totals and one line per test case with its outcome.

Usage: unit_test_summary.py <surefire report dir> <output file>
Exits 1 when the directory holds no test cases, so an empty test run cannot pass silently.
"""
import glob
import sys
import xml.etree.ElementTree as ET

report_dir, out_path = sys.argv[1], sys.argv[2]
rows = []
for path in sorted(glob.glob(report_dir + '/TEST-*.xml')):
    for case in ET.parse(path).getroot().iter('testcase'):
        cls = case.get('classname', '')
        name = case.get('name', '')
        status = 'PASS'
        for child in case:
            if child.tag in ('failure', 'error'):
                status = 'FAIL'
            elif child.tag == 'skipped':
                status = 'SKIPPED'
        rows.append((cls, name, status))

counts = {s: sum(1 for r in rows if r[2] == s) for s in ('PASS', 'FAIL', 'SKIPPED')}
lines = ['Unit tests: total=%d PASS=%d FAIL=%d SKIPPED=%d' % (len(rows), counts['PASS'], counts['FAIL'],
                                                            counts['SKIPPED'])]
lines += ['%s|%s|%s' % (status, cls, name) for cls, name, status in rows]
open(out_path, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
print(lines[0])
if not rows:
    print('::error title=unit-tests::no test cases found in ' + report_dir)
    sys.exit(1)
