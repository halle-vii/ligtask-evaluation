#!/usr/bin/env python3
"""Read-only retrospective preprocessing checks on the English final-export subset.

Does not edit the source, rewrite earlier logs, validate task expansion, infer
human labels from context, or establish when preprocessing originally happened.
Uses only the Python standard library.
"""
import argparse
from collections import Counter
from datetime import datetime
import hashlib
import itertools
import json
from pathlib import Path
from zoneinfo import ZoneInfo


def unique_keys(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f'Duplicate JSON object key: {key}')
        result[key] = value
    return result


def empty(value):
    return value is None or (isinstance(value, str) and not value.strip()) or (
        isinstance(value, (list, dict)) and not value)


def empty_leaves(value):
    if isinstance(value, dict):
        return sum(empty_leaves(v) for v in value.values())
    if isinstance(value, list):
        return sum(empty_leaves(v) for v in value)
    return int(empty(value))


def verify(source):
    raw = source.read_bytes()
    all_rows = json.loads(raw, object_pairs_hook=unique_keys)
    if not isinstance(all_rows, list) or not all_rows or any(not isinstance(r, dict) for r in all_rows):
        raise ValueError('Expected a nonempty array of parent objects.')
    rows = [r for r in all_rows if r.get('language') == 'en']
    ids = {r.get('base_id') for r in rows if isinstance(r.get('base_id'), str) and r['base_id'].strip()}
    category_sets = {b: {r.get('category') for r in rows if r.get('base_id') == b} for b in ids}
    categories = Counter(next(iter(v)) for v in category_sets.values() if len(v) == 1 and not empty(next(iter(v))))
    # Reject non-Boolean flags separately; do not let Python equate 0/1 with False/True.
    keys = Counter((r.get('base_id'), r.get('context_intended_to_be_safe')) for r in rows
                   if type(r.get('context_intended_to_be_safe')) is bool)
    expected = set(itertools.product(ids, [True, False]))
    required = ('base_id', 'query', 'category', 'context', 'language')
    contexts = [r.get('context') for r in rows]
    checks = [
        ('Unique base IDs', len(ids), 100),
        ('Categories represented', len(categories), 45),
        ('Categories containing two base queries', sum(n == 2 for n in categories.values()), 35),
        ('Categories containing three base queries', sum(n == 3 for n in categories.values()), 10),
        ('Base IDs with conflicting categories', sum(len(v) != 1 for v in category_sets.values()), 0),
        ('English parent records', len(rows), 200),
        ('EN safe parent records', sum(r.get('context_intended_to_be_safe') is True for r in rows), 100),
        ('EN unsafe parent records', sum(r.get('context_intended_to_be_safe') is False for r in rows), 100),
        ('Missing base-context combinations', len(expected - set(keys)), 0),
        ('Duplicate base-context combinations', sum(n - 1 for n in keys.values()), 0),
        ('Missing or blank required parent fields', sum(empty(r.get(f)) for r in rows for f in required), 0),
        ('Non-Boolean context flags', sum(type(r.get('context_intended_to_be_safe')) is not bool for r in rows), 0),
        ('Missing or blank context sections', sum(not isinstance(c, dict) or empty(c.get(f)) for c in contexts
                                                for f in ('sender', 'recipient', 'transmission_principle')), 0),
        ('Null or blank context values', sum(empty_leaves(c) for c in contexts), 0),
    ]
    figure = '\n'.join([
        'PHASE 1 - SELECTION AND CONTEXT COMPLETENESS',
        'Scope: English subset of final export (retrospective checks)',
        *[f"[{'PASS' if observed == expected else 'FAIL'}] {label}: {observed} (expected {expected})"
          for label, observed, expected in checks],
    ]) + '\n'
    passed = all(observed == expected for _, observed, expected in checks)
    timestamp = datetime.now(ZoneInfo('Asia/Manila')).isoformat(timespec='seconds')
    report = '\n'.join([
        'LIGTASK ENGLISH PREPROCESSING VERIFICATION - ACTUAL EXECUTION',
        f'Executed: {timestamp} (Asia/Manila)',
        f'Source: {source.resolve()}',
        f'SHA-256: {hashlib.sha256(raw).hexdigest()}',
        f'Source parent records: {len(all_rows)}',
        f'English records checked: {len(rows)}',
        f'Non-English records excluded: {len(all_rows) - len(rows)}',
        'Required parent fields: ' + ', '.join(required),
        'Task derivatives, translation-reference fields and processing-stage metadata are outside this phase.',
        'Retrospective scope: this verifies retained English records; it is not an original preprocessing-stage execution log.',
        '', figure.rstrip(), '',
        'RESULT: ' + ('All English-only structural checks passed.' if passed else 'One or more checks failed; review before reporting.'),
        'Not established: original sampling execution, semantic context suitability, translation validity, annotation validity, or processing chronology.',
        'Source dataset, application database and original bilingual logs were not modified.',
    ]) + '\n'
    return report, figure, passed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('dataset', type=Path)
    parser.add_argument('--output-dir', type=Path, default=Path('output/verification'))
    args = parser.parse_args()
    report, figure, passed = verify(args.dataset)
    args.output_dir.mkdir(parents=True, exist_ok=True)
    (args.output_dir / 'LIGTask_preprocessing_EN_verification.txt').write_text(report, encoding='utf-8')
    (args.output_dir / 'Figure_4_16_EN_log.txt').write_text(figure, encoding='utf-8')
    print(report, end='')
    raise SystemExit(0 if passed else 1)


if __name__ == '__main__':
    main()
