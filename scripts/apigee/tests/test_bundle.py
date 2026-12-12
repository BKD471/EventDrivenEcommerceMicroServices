import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET
import zipfile

FILE = Path(__file__).resolve().parents[1] / 'build.py'
spec = importlib.util.spec_from_file_location('apigee_build', FILE)
build = importlib.util.module_from_spec(spec)
spec.loader.exec_module(build)


class BundleTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads((build.SOURCE / 'config.example.json').read_text())
        self.files = build.render(self.config)

    def xml(self, path):
        return ET.fromstring(self.files['apiproxy/' + path])

    def test_bundle_is_reproducible_and_only_has_proxy_source(self):
        with tempfile.TemporaryDirectory() as tmp:
            first, second = Path(tmp) / 'one.zip', Path(tmp) / 'two.zip'
            self.assertEqual(build.write_bundle(self.files, first), build.write_bundle(self.files, second))
            with zipfile.ZipFile(first) as archive:
                self.assertEqual(sorted(self.files), archive.namelist())
                self.assertTrue(all(name.startswith('apiproxy/') and '..' not in name for name in archive.namelist()))
                self.assertTrue(all(info.date_time == (1980, 1, 1, 0, 0, 0) for info in archive.infolist()))

    def test_every_policy_step_and_resource_exists(self):
        policies = {Path(name).stem for name in self.files if name.startswith('apiproxy/policies/')}
        for name, data in self.files.items():
            if not name.endswith('.xml'):
                continue
            root = ET.fromstring(data)
            for step in root.findall('.//Step/Name'):
                self.assertIn(step.text, policies)
            for resource in root.findall('.//ResourceURL'):
                self.assertIn('apiproxy/resources/jsc/' + resource.text.removeprefix('jsc://'), self.files)

    def test_authentication_and_authorization_precede_quota_and_forwarding(self):
        proxy = self.xml('proxies/default.xml')
        steps = [s.text for s in proxy.findall('PreFlow/Request/Step/Name')]
        self.assertEqual(steps, ['JS-RequestGuard', 'RF-RejectRequest', 'VAK-Partner', 'VJWT-Access',
                                 'JS-Authorize', 'RF-RejectRequest', 'Q-Partner', 'AM-BackendRequest'])
        self.assertEqual(proxy.findtext('HTTPProxyConnection/BasePath'), '/partners/catalog/v1')
        jwt = self.xml('policies/VJWT-Access.xml')
        self.assertEqual(jwt.findtext('Algorithm'), 'RS256')
        self.assertEqual(jwt.findtext('Issuer'), self.config['oidc_issuer_uri'])
        self.assertEqual(jwt.findtext('Audience'), 'ecommerce-api')
        self.assertEqual(set(jwt.findtext('RequiredClaims').split(',')), {'sub','iss','aud','exp','scope'})
        self.assertIsNone(jwt.find('Source'))  # Default strips the Authorization Bearer prefix.

    def test_quota_is_product_bound_and_consumer_isolated(self):
        quota = self.xml('policies/Q-Partner.xml')
        self.assertEqual(quota.find('UseQuotaConfigInAPIProduct').get('stepName'), 'VAK-Partner')
        self.assertEqual(quota.find('Identifier').get('ref'), 'partner.quotaBucket')
        self.assertEqual(quota.findtext('Distributed'), 'true')
        self.assertEqual(quota.findtext('Synchronous'), 'true')
        products = build.product_documents('demo')
        self.assertEqual({p['quota'] for p in products}, {'10', '100'})
        self.assertTrue(all(p['quotaCounterScope'] == 'PROXY' for p in products))
        for product in products:
            operations = product['operationGroup']['operationConfigs'][0]['operations']
            self.assertEqual(operations, [{'resource':'/products','methods':['GET']},
                                         {'resource':'/products/*','methods':['GET']}])
        plans = json.loads((build.SOURCE / 'plans.json').read_text())
        buckets = [app['attributes'][0]['value'] for app in plans['apps']]
        self.assertEqual(len(buckets), len(set(buckets)))

    def test_forwarded_request_cannot_carry_api_key_or_spoofed_identity(self):
        policy = self.xml('policies/AM-BackendRequest.xml')
        self.assertIsNotNone(policy.find('Remove/Headers'))
        self.assertIsNotNone(policy.find('Remove/QueryParams'))
        self.assertIsNotNone(policy.find('Remove/Payload'))
        headers = {h.get('name'): h.text for h in policy.findall('Set/Headers/Header')}
        self.assertEqual(headers, {'Authorization':'{partner.authorization}', 'Accept':'application/json',
                                  'X-Correlation-Id':'{messageid}'})
        query = {q.get('name'): q.text for q in policy.findall('Set/QueryParams/QueryParam')}
        self.assertEqual(query, {'signedUrl':'false', 'page':'{partner.page}', 'size':'{partner.size}'})
        self.assertEqual(self.xml('targets/gateway.xml').findtext('HTTPTargetConnection/URL'),
                         'https://gateway.example.invalid/api/v1')

    def test_untrusted_configuration_cannot_change_xml_structure(self):
        self.config['oidc_audience'] = 'api<&"injected>'
        files = build.render(self.config)
        self.assertEqual(ET.fromstring(files['apiproxy/policies/VJWT-Access.xml']).findtext('Audience'),
                         self.config['oidc_audience'])

    def test_https_and_origin_boundaries(self):
        for value in ['http://gateway.example.com', 'https://user:password@example.com',
                      'https://example.com/api', 'https://example.com?next=x', 'https://example.com/#fragment']:
            with self.subTest(value=value):
                with self.assertRaises(ValueError):
                    build.render(dict(self.config, gateway_origin=value))
        with self.assertRaises(ValueError):
            build.render(dict(self.config, gateway_origin='http://example.com'), local=True)
        build.render(dict(self.config, gateway_origin='http://127.0.0.1:9081'), local=True)

    def test_workspace_has_products_apps_and_credential_debug_masks(self):
        with tempfile.TemporaryDirectory() as tmp:
            build.write_workspace(self.files, Path(tmp))
            root = Path(tmp)/'src/main/apigee'
            self.assertTrue((root/'apiproxies/partner-catalog/apiproxy/partner-catalog.xml').exists())
            masks = json.loads((root/'environments/demo/debugmask.json').read_text())['variables']
            self.assertIn('request.header.authorization', masks)
            self.assertIn('request.header.x-api-key', masks)
            apps = json.loads((root/'tests/catalog-consumers/developerapps.json').read_text())
            self.assertEqual(len(apps), 2)
            self.assertTrue(all('consumerKey' not in app for app in apps))


if __name__ == '__main__':
    unittest.main()
