#!/usr/bin/env python3
"""Build a reproducible Apigee ZIP and optional Cloud Code workspace. No network calls."""
import argparse
import hashlib
import json
import re
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from urllib.parse import urlsplit
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'deploy/apigee/catalog'
PROXY = 'partner-catalog'
CONFIG_KEYS = {'gateway_origin', 'oidc_issuer_uri', 'oidc_jwks_uri', 'oidc_audience'}


def validate_config(config, local=False):
    if set(config) != CONFIG_KEYS or not all(isinstance(value, str) and value for value in config.values()):
        raise ValueError('Configuration must contain exactly four nonempty string keys: ' + ', '.join(sorted(CONFIG_KEYS)))
    for key in CONFIG_KEYS - {'oidc_audience'}:
        value = config[key]
        url = urlsplit(value)
        if url.username or url.password or url.query or url.fragment or not url.hostname or any(c.isspace() for c in value):
            raise ValueError(key + ' must be an absolute URL without credentials/query/fragment/whitespace')
        allowed_http = local and url.scheme == 'http' and url.hostname in {'localhost', '127.0.0.1', 'host.docker.internal'}
        if url.scheme != 'https' and not allowed_http:
            raise ValueError(key + ' requires HTTPS; --local permits HTTP loopback/Docker-host fixtures only')
        if key == 'gateway_origin' and url.path not in {'', '/'}:
            raise ValueError('gateway_origin must be an origin without an application path')
    if any(c.isspace() for c in config['oidc_audience']):
        raise ValueError('oidc_audience must be a single audience identifier')
    return config


def render(config, local=False):
    validate_config(config, local)
    replacements = {
        '__GATEWAY_ORIGIN__': config['gateway_origin'].rstrip('/'),
        '__OIDC_ISSUER_URI__': config['oidc_issuer_uri'],
        '__OIDC_JWKS_URI__': config['oidc_jwks_uri'],
        '__OIDC_AUDIENCE__': config['oidc_audience'],
    }
    files = {}
    for path in sorted((SOURCE / 'apiproxy').rglob('*')):
        if not path.is_file():
            continue
        if path.suffix not in {'.xml', '.js'}:
            raise ValueError('Unexpected proxy source file: ' + str(path))
        content = path.read_text()
        for token, value in replacements.items():
            content = content.replace(token, escape(value, {'"': '&quot;', "'": '&apos;'}))
        if re.search(r'__[A-Z_]+__', content):
            raise ValueError('Unresolved template variable in ' + str(path))
        if path.suffix == '.xml':
            ET.fromstring(content)
        files[str(path.relative_to(SOURCE)).replace('\\', '/')] = content.encode()
    return files


def product_documents(environment):
    plans = json.loads((SOURCE / 'plans.json').read_text())
    return [dict(plan,
        approvalType='auto',
        attributes=[{'name': 'access', 'value': 'private'}],
        environments=[environment],
        quotaCounterScope='PROXY',
        operationGroup={
            'operationConfigType': 'proxy',
            'operationConfigs': [{'apiSource': PROXY, 'operations': [
                {'resource': '/products', 'methods': ['GET']},
                {'resource': '/products/*', 'methods': ['GET']},
            ]}],
        }) for plan in plans['products']]


def write_bundle(files, output):
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, 'w', compression=zipfile.ZIP_STORED) as archive:
        for name, content in sorted(files.items()):
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, content)
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    output.with_suffix('.zip.sha256').write_text(digest + '  ' + output.name + '\n')
    return digest


def write_workspace(files, directory):
    root = directory / 'src/main/apigee'
    for name, content in files.items():
        path = root / 'apiproxies' / PROXY / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)
    (root / 'sharedflows').mkdir(parents=True, exist_ok=True)
    environment = root / 'environments/demo'
    environment.mkdir(parents=True, exist_ok=True)
    documents = {
        'deployments.json': {'proxies': [PROXY], 'sharedflows': []},
        'targetservers.json': [],
        'flowhooks.json': {},
        'debugmask.json': {'variables': [
            'request.header.authorization', 'request.header.x-api-key',
            'partner.authorization', 'verifyapikey.VAK-Partner.client_id',
            'verifyapikey.VAK-Partner.client_secret',
        ]},
    }
    for name, document in documents.items():
        (environment / name).write_text(json.dumps(document, indent=2) + '\n')
    tests = root / 'tests/catalog-consumers'
    tests.mkdir(parents=True, exist_ok=True)
    plans = json.loads((SOURCE / 'plans.json').read_text())
    resources = {
        'products.json': product_documents('demo'),
        'developers.json': [{'email': 'catalog-demo@example.invalid', 'firstName': 'Catalog',
                             'lastName': 'Demo', 'userName': 'catalog-demo'}],
        'developerapps.json': [dict(app, developerEmail='catalog-demo@example.invalid',
                                    keyExpiresIn='86400000') for app in plans['apps']],
        'maps.json': [],
    }
    for name, document in resources.items():
        (tests / name).write_text(json.dumps(document, indent=2) + '\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=ROOT / 'target/apigee/partner-catalog.zip')
    parser.add_argument('--workspace', type=Path, help='Also render a Cloud Code single-repository workspace')
    parser.add_argument('--local', action='store_true', help='Allow HTTP local fixture origins; never use for managed deployment')
    args = parser.parse_args()
    try:
        files = render(json.loads(args.config.read_text()), args.local)
        digest = write_bundle(files, args.output)
        if args.workspace:
            write_workspace(files, args.workspace)
    except (ValueError, OSError, ET.ParseError) as error:
        parser.error(str(error))
    print('Built ' + str(args.output) + ' SHA256 ' + digest)
    if args.workspace:
        print('Cloud Code workspace: ' + str(args.workspace))


if __name__ == '__main__':
    main()
