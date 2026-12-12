/* Node's test runner executes the actual ES5 policy resources against a flow-variable fixture.
 * This does not simulate VerifyJWT, VerifyAPIKey, Quota, AssignMessage, or Apigee itself. */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.resolve(__dirname, '../../../deploy/apigee/catalog/apiproxy/resources/jsc');
function run(script, input) {
    const values = {...input};
    vm.runInNewContext(fs.readFileSync(path.join(root, script + '.js'), 'utf8'), {
        context: { getVariable: name => values[name] ?? null, setVariable: (name, value) => { values[name] = value; } }
    }, {timeout: 1000});
    return values;
}
function request(suffix = '/products', query = '', verb = 'GET') {
    return {'proxy.pathsuffix': suffix, 'request.verb': verb, 'request.querystring': query,
        'request.header.authorization': 'Bearer signed-fixture', 'messageid': 'generated-id'};
}
function identity(overrides = {}) {
    return {'jwt.VJWT-Access.decoded.claim.scope': '"catalog:read orders:read"',
        'jwt.VJWT-Access.decoded.claim.sub': '"partner-user"',
        'verifyapikey.VAK-Partner.apiproduct.name': 'catalog-starter',
        'verifyapikey.VAK-Partner.quota_id': 'consumer-a',
        'verifyapikey.VAK-Partner.apiproduct.developer.quota.limit': '10',
        'verifyapikey.VAK-Partner.apiproduct.developer.quota.interval': '1',
        'verifyapikey.VAK-Partner.apiproduct.developer.quota.timeunit': 'minute', ...overrides};
}
for (const suffix of ['/products', '/products/1', '/products/2147483647']) {
    test('allows GET ' + suffix, () => assert.equal(run('request-guard', request(suffix))['partner.rejected'], false));
}
for (const suffix of ['/products/', '/products/create', '/products/presigned-url', '/products/download-url',
    '/products/reservations', '/products/category/1', '/products/1/extra', '/products/../payments',
    '/products/%2e%2e', '/products/1;delete', '/products/-1', '/products/1%2fextra', '/payments', '']) {
    test('rejects path ' + suffix, () => {
        const got = run('request-guard', request(suffix));
        assert.equal(got['partner.rejected'], true); assert.equal(got['partner.status'], 404);
    });
}
for (const verb of ['POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS']) {
    test('rejects verb ' + verb, () => assert.equal(run('request-guard', request('/products', '', verb))['partner.status'], 404));
}
test('accepts bounded pagination and ignores requested signed URL flag', () => {
    const got = run('request-guard', request('/products', 'page=2&size=100&signedUrl=true'));
    assert.equal(got['partner.rejected'], false);
    assert.equal(got['partner.page'], '2'); assert.equal(got['partner.size'], '100');
    assert.equal(got['partner.authorization'], 'Bearer signed-fixture');
    assert.equal(got['partner.signedUrl'], undefined);
});
for (const query of ['size=101', 'size=0', 'size=-1', 'page=10001', 'page=x', 'size=1.5',
    'size=2&size=3', 'size=2&%73ize=3', 'api_key=secret', 'url=http://bad', 'page=%', 'page', 'page=1=2']) {
    test('rejects query ' + query, () => assert.equal(run('request-guard', request('/products', query))['partner.status'], 400));
}
test('registered consumers have separate stable quota buckets', () => {
    const a = run('authorize', identity());
    const b = run('authorize', identity({'verifyapikey.VAK-Partner.quota_id': 'consumer-b'}));
    assert.equal(a['partner.quotaBucket'], 'catalog-starter:consumer-a');
    assert.notEqual(a['partner.quotaBucket'], b['partner.quotaBucket']);
});
test('untrusted request quota or identity headers cannot select the quota bucket', () => {
    const got = run('authorize', identity({'request.header.quota_id': 'evil', 'request.header.x-customer-id': 'admin'}));
    assert.equal(got['partner.quotaBucket'], 'catalog-starter:consumer-a');
});
for (const scope of ['"catalog:read-extra"', '"orders:read"', 'null', '["catalog:read"]', 'bad-json']) {
    test('rejects inappropriate scope ' + scope, () => assert.equal(
        run('authorize', identity({'jwt.VJWT-Access.decoded.claim.scope': scope}))['partner.status'], 403));
}
for (const subject of ['null', '""', '"   "', '42']) {
    test('rejects inappropriate subject ' + subject, () => assert.equal(
        run('authorize', identity({'jwt.VJWT-Access.decoded.claim.sub': subject}))['partner.status'], 403));
}
for (const [field, value] of [['apiproduct.name', 'other-product'], ['quota_id', ''], ['quota_id', 'unsafe:id'],
    ['apiproduct.developer.quota.limit', ''], ['apiproduct.developer.quota.interval', '0'],
    ['apiproduct.developer.quota.timeunit', 'hour']]) {
    test('fails closed on invalid registered configuration ' + field, () => assert.equal(
        run('authorize', identity({['verifyapikey.VAK-Partner.' + field]: value}))['partner.status'], 403));
}
for (const [input, status, code] of [
    [{'oauthV2.VAK-Partner.failed': true}, 401, 'invalid_credentials'],
    [{'jwt.VJWT-Access.failed': true}, 401, 'invalid_credentials'],
    [{'fault.name': 'QuotaViolation'}, 429, 'quota_exceeded'],
    [{'partner.status': 403, 'partner.errorCode': 'insufficient_scope'}, 403, 'insufficient_scope'],
    [{'fault.name': 'TargetConnectionFailed'}, 502, 'upstream_unavailable'],
    [{'fault.name': 'GatewayTimeout'}, 504, 'upstream_timeout'],
    [{'fault.name': 'UnexpectedInternalFailure', 'error.message': 'secret details'}, 500, 'proxy_error']
]) {
    test('safe fault response ' + code, () => {
        const got = run('normalize-fault', {...input, messageid: 'test-correlation'});
        assert.equal(got['partner.status'], status);
        assert.deepEqual(JSON.parse(got['partner.errorBody']), {error: {code, correlationId: 'test-correlation'}});
        assert.ok(!got['partner.errorBody'].includes('secret'));
    });
}
