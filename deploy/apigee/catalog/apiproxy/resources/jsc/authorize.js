/* Only verified policy output is authoritative; request identity headers are ignored. */
(function () {
    function reject(code) {
        context.setVariable("partner.rejected", true);
        context.setVariable("partner.status", 403);
        context.setVariable("partner.errorCode", code);
    }
    function claim(name) {
        var raw = context.getVariable("jwt.VJWT-Access.decoded.claim." + name);
        return raw === null || raw === undefined ? null : JSON.parse(String(raw));
    }
    try {
        var scope = claim("scope");
        var subject = claim("sub");
        if (typeof scope !== "string" || scope.split(/\s+/).indexOf("catalog:read") === -1 ||
                typeof subject !== "string" || !/\S/.test(subject)) {
            reject("insufficient_scope");
            return;
        }
    } catch (error) {
        reject("invalid_identity_claims");
        return;
    }
    var product = String(context.getVariable("verifyapikey.VAK-Partner.apiproduct.name") || "");
    var bucket = String(context.getVariable("verifyapikey.VAK-Partner.quota_id") || "");
    var limit = String(context.getVariable("verifyapikey.VAK-Partner.apiproduct.developer.quota.limit") || "");
    var interval = String(context.getVariable("verifyapikey.VAK-Partner.apiproduct.developer.quota.interval") || "");
    var unit = String(context.getVariable("verifyapikey.VAK-Partner.apiproduct.developer.quota.timeunit") || "");
    if (["catalog-starter", "catalog-partner"].indexOf(product) === -1 ||
            !/^[A-Za-z0-9_-]{1,80}$/.test(bucket) || !/^[1-9][0-9]*$/.test(limit) ||
            interval !== "1" || unit !== "minute") {
        reject("invalid_product_configuration");
        return;
    }
    // quota_id is provisioned by the operator on the registered application, stable across key rotation.
    context.setVariable("partner.quotaBucket", product + ":" + bucket);
}());
