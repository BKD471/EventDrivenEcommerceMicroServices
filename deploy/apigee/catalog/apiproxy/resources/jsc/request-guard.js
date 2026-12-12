/* ES5-compatible Apigee JavaScript. Do not log credentials or payloads. */
(function () {
    function reject(status, code) {
        context.setVariable("partner.rejected", true);
        context.setVariable("partner.status", status);
        context.setVariable("partner.errorCode", code);
    }
    context.setVariable("partner.rejected", false);
    var suffix = String(context.getVariable("proxy.pathsuffix") || "");
    if (context.getVariable("request.verb") !== "GET" || !/^\/products(?:\/[0-9]+)?$/.test(suffix)) {
        reject(404, "operation_not_available");
        return;
    }
    var query = String(context.getVariable("request.querystring") || "");
    var values = {page: "1", size: "20"};
    var seen = {};
    try {
        if (query.length > 1024) { throw new Error("query too long"); }
        if (query) {
            var parts = query.split("&");
            for (var i = 0; i < parts.length; i++) {
                var pair = parts[i].split("=");
                if (pair.length !== 2) { throw new Error("invalid query pair"); }
                var name = decodeURIComponent(pair[0].replace(/\+/g, " "));
                var value = decodeURIComponent(pair[1].replace(/\+/g, " "));
                if (["page", "size", "signedUrl"].indexOf(name) === -1 || seen[name]) {
                    throw new Error("unknown or duplicate parameter");
                }
                seen[name] = true;
                // A caller can never opt in to signed S3 URLs through this proxy.
                if (name === "signedUrl") { continue; }
                if (!/^[1-9][0-9]*$/.test(value) || Number(value) > (name === "size" ? 100 : 10000)) {
                    throw new Error("invalid pagination");
                }
                values[name] = value;
            }
        }
    } catch (error) {
        reject(400, "invalid_query");
        return;
    }
    context.setVariable("partner.page", values.page);
    context.setVariable("partner.size", values.size);
    // Captured before sanitization; VJWT-Access must verify it before it is forwarded.
    context.setVariable("partner.authorization", context.getVariable("request.header.authorization"));
}());
