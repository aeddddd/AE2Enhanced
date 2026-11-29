#!/usr/bin/env python3
"""Emit GitHub Actions error annotations from the Gradle log and test reports.

Actions logs require a GitHub login even for public repositories. Annotations are
visible to anonymous viewers, so failed tasks, compile errors and failed tests are
mirrored here instead of relying on the job summary.
"""
import glob
import os
import re
import xml.etree.ElementTree as ET


def esc(value):
    return (value or '').replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A')


def emit(message, file=None, line=None, title=None):
    attrs = []
    if file:
        attrs.append('file=' + file)
    if line:
        attrs.append('line=' + str(line))
    if title:
        attrs.append('title=' + esc(title))
    suffix = (' ' + ','.join(attrs)) if attrs else ''
    print('::error' + suffix + '::' + esc(message))


def annotate_log():
    if not os.path.exists('build.log'):
        return
    text = open('build.log', encoding='utf-8', errors='ignore').read()
    for match in re.finditer(r"\* What went wrong:\n(.*?)(?:\n\n\* Try:|\Z)", text, re.S):
        emit('Gradle: ' + match.group(1).strip()[:1500])
    for match in re.finditer(r"Execution failed for task '([^']+)'\.", text):
        emit('Gradle task failed: ' + match.group(1))
    for match in re.finditer(r"^(.+?):(\d+): error: (.+)$", text, re.M):
        emit('Compile error: ' + match.group(3), file=match.group(1), line=match.group(2))


def annotate_tests():
    count = 0
    for path in glob.glob('build/test-results/test/*.xml'):
        try:
            root = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        for case in root.iter('testcase'):
            failures = list(case.findall('failure')) + list(case.findall('error'))
            for failure in failures:
                cls = case.get('classname', '')
                name = case.get('name', '')
                message = (failure.get('message') or failure.text or '').strip()
                emit(cls + '.' + name + ': ' + message[:800],
                     file=cls.replace('.', '/') + '.java', title=name)
                count += 1
    if count:
        emit('Total failed tests: ' + str(count))


annotate_log()
annotate_tests()
