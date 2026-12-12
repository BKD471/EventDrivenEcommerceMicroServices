(function () {
    var status = Number(context.getVariable("partner.status")) || 500;
    var code = context.getVariable("partner.errorCode") || "proxy_error";
    function failed(name) { return String(context.getVariable(name)) === "true"; }
    var fault = String(context.getVariable("fault.name") || "");
    if (failed("ratelimit.Q-Partner.failed") || fault === "QuotaViolation") {
        status = 429; code = "quota_exceeded";
    } else if (failed("jwt.VJWT-Access.failed") || failed("oauthV2.VAK-Partner.failed") ||
            failed("verifyapikey.VAK-Partner.failed")) {
        status = 401; code = "invalid_credentials";
    } else if (status === 500 && (fault === "TargetConnectionFailed" || fault === "ServiceUnavailable")) {
        status = 502; code = "upstream_unavailable";
    } else if (status === 500 && (fault === "GatewayTimeout" || fault === "TargetTimeout")) {
        status = 504; code = "upstream_timeout";
    }
    context.setVariable("partner.status", status);
    context.setVariable("partner.errorBody", JSON.stringify({
        error: {code: code, correlationId: String(context.getVariable("messageid") || "")}
    }));
}());
