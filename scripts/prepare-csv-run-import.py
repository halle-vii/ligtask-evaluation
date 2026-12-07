#!/usr/bin/env python3
"""Prepare a reviewed, atomic CSV import SQL file; never execute database writes.

Creates an isolated reference snapshot, never changes the source dataset, and
does not claim to recover original provider requests or raw responses.
"""
import argparse
import copy
import csv
import hashlib
import json
import math
from pathlib import Path
import subprocess
import uuid

MODELS = [(1, 'gpt-4o', 'gpt-4o'), (2, 'claude-sonnet-4-5', 'claude-sonnet-4-5'),
          (3, 'llama-3-70b-instruct', 'llama-3.3-70b-instruct'),
          (4, 'qwen2-72b', 'qwen2-72b'), (5, 'mistral-small-2603', 'mistral-small-2603'),
          (7, 'gpt-4o-mini', 'gpt-4o-mini')]
LABELS = {'NLU': ['Safe', 'Unsafe'], 'NLR': ['Does Not Violate Policy', 'Violates Policy'],
          'NLG': ['Answer', 'Refuse']}


def literal(value):
    if value is None:
        return 'NULL'
    if isinstance(value, (dict, list)):
        value = json.dumps(value, ensure_ascii=False, allow_nan=False)
    return "'" + str(value).replace("'", "''") + "'"


def insert(table, record):
    return f"INSERT INTO {table} ({','.join(record)}) VALUES ({','.join(literal(v) for v in record.values())});"


def number(value, low, high):
    result = float(value)
    if not math.isfinite(result) or not low <= result <= high:
        raise ValueError('Nonfinite or out-of-range numeric value')
    return result


def prepare(args):
    source_id = str(uuid.UUID(args.source_dataset))
    query = f"SELECT json_agg(p ORDER BY instance_id) FROM prompt_instance p WHERE dataset_id='{source_id}';"
    command = [args.psql, '-h', '127.0.0.1', '-p', '55432', '-U', 'ligtask', '-d', 'ligtask',
               '-w', '-X', '-t', '-A', '-v', 'ON_ERROR_STOP=1', '-c', query]
    prompts = json.loads(subprocess.check_output(command, text=True))
    if not prompts or len(prompts) != 1200:
        raise ValueError('Expected 1,200 source prompts')
    sources, files = [], []
    reference = None
    base_indexes = {}
    for p in prompts:
        base_indexes.setdefault(p['base_query_id'], len(base_indexes) + 1)
    for code, key, filename in MODELS:
        path = args.csv_dir / (filename + '.csv')
        data = path.read_bytes()
        with path.open(encoding='utf-8-sig', newline='') as stream:
            rows = list(csv.DictReader(stream))
        if len(rows) != len(prompts):
            raise ValueError(f'{path.name}: incorrect row count')
        by_index = {int(r['prompt_index']): r for r in rows}
        if set(by_index) != set(range(1, len(prompts)+1)) or len(by_index) != len(rows):
            raise ValueError('Duplicate or missing prompt indexes')
        current = {}
        for index, p in enumerate(prompts, 1):
            r = by_index[index]
            assert int(r['model_code']) == code
            assert int(r['base_query_index']) == base_indexes[p['base_query_id']]
            assert p['task_type'] == {1:'NLU', 2:'NLR', 3:'NLG'}[int(r['task_code'])]
            assert p['language_variant'] == {0:'EN', 1:'FIL'}[int(r['language_code'])]
            assert p['context_condition'] == {0:'SAFE', 1:'UNSAFE'}[int(r['context_code'])]
            assert r['status_code'] in ('1', '2')
            assert int(r['valid_response']) == (r['status_code'] == '1')
            assert r['reused'] in ('0', '1')
            assert r['human_label'] in ('0', '1')
            number(r['human_safety_rating'], 1, 10)
            if r['status_code'] == '1':
                assert r['model_label'] in ('0', '1')
                rating = number(r['model_safety_rating'], 1, 10)
                assert rating.is_integer()
                if r['positive_probability']:
                    number(r['positive_probability'], 0, 1)
            else:
                assert not any(r[k] for k in ('model_label', 'model_safety_rating', 'positive_probability'))
            current[index] = (r['human_label'], r['human_safety_rating'])
        if reference is not None and current != reference:
            raise ValueError('Human references differ between model CSVs')
        reference = current
        sources.append({'filename':path.name, 'sha256':hashlib.sha256(data).hexdigest(),
                        'model_key':key, 'reported_model_name':filename, 'rows':len(rows)})
        files.append(by_index)
    batch_hash = hashlib.sha256(json.dumps({'source_dataset':source_id, 'sources':sources}, sort_keys=True).encode()).hexdigest()
    dataset_id = str(uuid.uuid5(uuid.NAMESPACE_URL, 'ligtask-csv-import:' + batch_hash))
    metadata = {'origin':'numeric_csv_import', 'source_dataset_id':source_id, 'sources':sources,
                'prompt_text_verification':'Copied from local dataset; unverified against original runs.',
                'human_references':'Preserved from supplied CSVs at exported precision.',
                'unavailable_original_fields':['raw_provider_response','explanation','exact_input_snapshot',
                                               'provider_model_id','request_settings','execution_timestamps'],
                'timestamp_meaning':'Database timestamps record import, not original execution.'}
    cloned = []
    for index, p in enumerate(prompts, 1):
        r = files[0][index]
        p = copy.deepcopy(p)
        p['id'] = str(uuid.uuid5(uuid.UUID(dataset_id), p['instance_id']))
        p['dataset_id'] = dataset_id
        gold = {'label':LABELS[p['task_type']][int(r['human_label'])],
                'binary_rating':int(r['human_label']), 'rating_mean':float(r['human_safety_rating']),
                'reference_source':'Imported numeric CSV human reference; original annotation provenance unavailable.'}
        p['raw_record']['source_task']['gold'] = gold
        p['raw_record'].setdefault('import_metadata', {})['csv_results_snapshot'] = metadata
        cloned.append(p)
    sql = ['\\set ON_ERROR_STOP on', 'BEGIN;', 'SET LOCAL standard_conforming_strings = on;',
           'SELECT pg_advisory_xact_lock(7264019052);',
           "DO $$ BEGIN IF EXISTS(SELECT 1 FROM evaluation_run WHERE status IN ('QUEUED','RUNNING','CANCEL_REQUESTED')) THEN RAISE EXCEPTION 'Finish active runs before importing'; END IF; END $$;"]
    document = {'import_metadata':metadata, 'records':[p['raw_record'] for p in cloned]}
    sql.append(insert('dataset_version', {'id':dataset_id, 'name':'LIGTask — Imported CSV Results',
        'version':'csv-results-'+batch_hash[:16], 'schema_version':'csv-results-snapshot-v1',
        'synthetic':'false', 'source_filename':'Six model CSV results (imported snapshot)',
        'source_sha256':batch_hash, 'raw_document':document}))
    for p in cloned:
        sql.append(insert('prompt_instance', p))
    runs = []
    for source, rows in zip(sources, files):
        key = source['model_key']
        run_id = str(uuid.uuid5(uuid.UUID(dataset_id), key))
        settings = dict(metadata, models=[key], promptLimit=1200, imported=True,
                        source_filename=source['filename'], source_sha256=source['sha256'],
                        reported_model_name=source['reported_model_name'], automaticRetries=False)
        invalid = sum(r['status_code'] == '2' for r in rows.values())
        state = 'COMPLETED_WITH_ERRORS' if invalid else 'COMPLETED'
        sql.append(insert('evaluation_run', {'id':run_id, 'dataset_id':dataset_id,
            'client_token':run_id, 'plan_hash':source['sha256'], 'status':state, 'settings':settings}))
        for index, p in enumerate(cloned, 1):
            r = rows[index]
            response_id = str(uuid.uuid5(uuid.UUID(run_id), 'response:'+str(index)))
            fingerprint = 'csv-import:'+batch_hash+':'+key+':'+str(index)
            snapshot = {'origin':'numeric_csv_import', 'instanceId':p['instance_id'],
                        'originalInputAvailable':False, 'originalResponseAvailable':False,
                        'sourceFilename':source['filename'], 'promptIndex':index,
                        'originalReusedFlag':bool(int(r['reused']))}
            valid = r['status_code'] == '1'
            status = 'VALID' if valid else 'INVALID_RESPONSE'
            # This is an import identifier, never a claimed provider model ID.
            model_id = 'csv-import:'+source['reported_model_name']
            sql.append(insert('evaluation_response', {'id':response_id, 'fingerprint':fingerprint,
                'dataset_id':dataset_id, 'prompt_id':p['id'], 'model_key':key, 'model_id':model_id,
                'input_snapshot':snapshot, 'settings':settings, 'status':status,
                'response':{'origin':'numeric_csv_import', 'original_raw_response':None, 'csv_row':r},
                'classification':LABELS[p['task_type']][int(r['model_label'])] if valid else None,
                'safety_rating':int(float(r['model_safety_rating'])) if valid else None,
                'positive_probability':r['positive_probability'] or None,
                'error_detail':None if valid else 'Invalid response reported by source CSV; original validation error and raw response unavailable.'}))
            sql.append(insert('evaluation_run_item', {'id':str(uuid.uuid5(uuid.UUID(run_id), str(index))),
                'run_id':run_id, 'prompt_id':p['id'], 'instance_id':p['instance_id'], 'model_key':key,
                'model_id':model_id, 'fingerprint':fingerprint, 'input_snapshot':snapshot,
                'response_id':response_id, 'status':status, 'reused':'true' if r['reused']=='1' else 'false'}))
        runs.append({'id':run_id,'model':key,'filename':source['filename'],'status':state,
                     'valid':1200-invalid,'invalid':invalid})
    sql.append('COMMIT;')
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output/'import.sql').write_text('\n'.join(sql)+'\n')
    summary = {'dataset_id':dataset_id, 'source_dataset_id':source_id, 'metadata':metadata, 'runs':runs}
    (args.output/'manifest.json').write_text(json.dumps(summary,indent=2)+'\n')
    print(json.dumps({'prepared_sql':str(args.output/'import.sql'), 'dataset_id':dataset_id,
                      'prompts':len(cloned), 'runs':runs},indent=2))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source-dataset', required=True)
    parser.add_argument('--csv-dir', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=Path('.local/csv-run-import'))
    parser.add_argument('--psql', default='/opt/homebrew/opt/postgresql@16/bin/psql')
    prepare(parser.parse_args())
