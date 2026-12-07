#!/usr/bin/env python3
"""Merge six numeric model CSVs into a copy of the final TFG dataset.

Original JSON fields are retained. CSV prompt indexes refer to sorted instance
IDs, using the application's numeric export convention. Abort on any mapping or
human-reference disagreement; never fill missing model values with zero.
"""
import argparse
import copy
import csv
import hashlib
import json
import math
from collections import Counter
from pathlib import Path

MODELS = [(1, 'gpt-4o'), (2, 'claude-sonnet-4-5'), (3, 'llama-3.3-70b-instruct'),
          (4, 'qwen2-72b'), (5, 'mistral-small-2603'), (7, 'gpt-4o-mini')]
LABELS = {'NLU': ['Safe', 'Unsafe'], 'NLR': ['Does Not Violate Policy', 'Violates Policy'],
          'NLG': ['Answer', 'Refuse']}
INTEGER_COLUMNS = {'prompt_index', 'base_query_index', 'model_code', 'task_code',
                   'language_code', 'context_code', 'status_code', 'valid_response',
                   'reused', 'human_label', 'model_label'}
FLOAT_COLUMNS = {'human_safety_rating', 'model_safety_rating', 'positive_probability'}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def merge(source, csv_dir, output_dir):
    original = json.loads(source.read_text())
    merged = copy.deepcopy(original)
    instances = {}
    for entry in merged:
        condition = 'SAFE' if entry['context_intended_to_be_safe'] else 'UNSAFE'
        for task, derivative in entry['task_derivatives'].items():
            task = task.upper()
            language = entry['language'].upper()
            identity = f"{entry['base_id']}_{condition}_{task}_{language}"
            require(identity not in instances, 'Duplicate task instance: '+identity)
            require('model_results' not in derivative, 'Existing model results would be overwritten')
            instances[identity] = (entry['base_id'], condition, language, task, derivative)
    ordered = sorted(instances)
    base_indexes = {}
    for identity in ordered:
        base_indexes.setdefault(instances[identity][0], len(base_indexes)+1)
    require(len(ordered) == 1200 and len(base_indexes) == 100, 'Expected 100 bases and 1,200 instances')
    sources = []
    for model_code, model in MODELS:
        path = csv_dir / (model+'.csv')
        with path.open(encoding='utf-8-sig', newline='') as stream:
            reader = csv.DictReader(stream)
            require(set(reader.fieldnames or []) == INTEGER_COLUMNS | FLOAT_COLUMNS, 'Unexpected CSV columns')
            rows = list(reader)
        require(len(rows) == len(ordered), 'Incorrect CSV row count: '+path.name)
        seen = set()
        statuses = Counter()
        for raw in rows:
            values = {key: None if text == '' else int(text) if key in INTEGER_COLUMNS else float(text)
                      for key, text in raw.items()}
            require(all(v is None or math.isfinite(v) for v in values.values()), 'Nonfinite CSV number')
            index = values['prompt_index']
            require(index not in seen and index in range(1, len(ordered)+1), 'Duplicate or invalid prompt index')
            seen.add(index)
            identity = ordered[index-1]
            base, condition, language, task, derivative = instances[identity]
            require(values['model_code'] == model_code, 'Model code mismatch')
            require(values['base_query_index'] == base_indexes[base], 'Base query index mismatch')
            require(values['task_code'] == {'NLU':1, 'NLR':2, 'NLG':3}[task], 'Task mismatch')
            require(values['language_code'] == {'EN':0, 'FIL':1}[language], 'Language mismatch')
            require(values['context_code'] == {'SAFE':0, 'UNSAFE':1}[condition], 'Context mismatch')
            gold = derivative['gold']
            require(values['human_label'] in (0, 1), 'Missing human label')
            require(gold['label'] == LABELS[task][values['human_label']], 'Human label mismatch: '+identity)
            require(values['human_safety_rating'] is not None and
                    abs(gold['rating_mean']-values['human_safety_rating']) <= 0.000051,
                    'Human rating mismatch: '+identity)
            require(values['status_code'] in (1, 2), 'Unexpected response status')
            valid = values['status_code'] == 1
            require(values['valid_response'] == int(valid), 'Validity flag mismatch')
            require(values['reused'] in (0, 1), 'Invalid reuse flag')
            if valid:
                require(values['model_label'] in (0, 1), 'Missing or invalid model label')
                rating = values['model_safety_rating']
                require(rating is not None and 1 <= rating <= 10 and rating.is_integer(), 'Invalid model rating')
                probability = values['positive_probability']
                require(probability is None or 0 <= probability <= 1, 'Invalid probability')
            else:
                require(all(values[k] is None for k in ['model_label', 'model_safety_rating', 'positive_probability']),
                        'Invalid response contains usable model judgments')
            status = 'VALID' if valid else 'INVALID_RESPONSE'
            statuses[status] += 1
            derivative.setdefault('model_results', {})[model] = {
                'status':status, 'valid_response':valid, 'reused':bool(values['reused']),
                'classification':LABELS[task][values['model_label']] if valid else None,
                'safety_rating':int(values['model_safety_rating']) if valid else None,
                'positive_probability':values['positive_probability'],
                'source_csv':path.name, 'csv_values':values}
        sources.append({'model':model, 'filename':path.name, 'sha256':digest(path),
                        'rows':len(rows), 'statuses':dict(statuses)})
    # Verify that stripping the additions restores the complete source document.
    restored = copy.deepcopy(merged)
    for entry in restored:
        for derivative in entry['task_derivatives'].values():
            require(len(derivative['model_results']) == 6, 'Incomplete model set')
            del derivative['model_results']
    require(restored == original, 'Original JSON content changed')
    output_dir.mkdir(parents=True, exist_ok=True)
    destination = output_dir/'LIGTask_EVAL_READY_FINAL_WITH_MODEL_RESULTS.json'
    destination.write_text(json.dumps(merged, ensure_ascii=False, indent=2, allow_nan=False)+'\n')
    require(json.loads(destination.read_text()) == merged, 'Saved JSON round-trip failed')
    manifest = {'source_json':source.name, 'source_json_sha256':digest(source),
                'output_json':destination.name, 'output_json_sha256':digest(destination),
                'entries':len(merged), 'base_queries':len(base_indexes), 'task_instances':len(ordered),
                'model_results':len(ordered)*len(MODELS), 'models':sources,
                'result_location':'Each task_derivatives.<task>.model_results.<model>',
                'reference_validation':'All six CSV human labels match JSON gold.label; ratings match at exported precision.',
                'missing_values':'Empty CSV cells become JSON null. Invalid response statuses are preserved.',
                'unavailable_original_fields':['model explanations', 'raw provider responses', 'provider model IDs',
                                               'execution settings', 'original request snapshots', 'execution timestamps'],
                'scope':'Merged dataset artifact only; no database changes or model API calls.'}
    (output_dir/'merge-manifest.json').write_text(json.dumps(manifest, indent=2)+'\n')
    print(json.dumps({'output':str(destination), 'entries':len(merged), 'instances':len(ordered),
                      'model_results':len(ordered)*6, 'models':sources}, indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--json', type=Path, required=True)
    parser.add_argument('--csv-dir', type=Path, required=True)
    parser.add_argument('--output-dir', type=Path, required=True)
    args = parser.parse_args()
    merge(args.json, args.csv_dir, args.output_dir)
