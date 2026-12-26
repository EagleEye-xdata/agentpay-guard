"""Small helper for calling the Java backend. Uses only Python's standard library."""
import json
import os
import urllib.error
import urllib.request

BASE = os.getenv("AGENTPAY_URL", "http://localhost:8081")
USER_KEY = os.getenv("USER_KEY", "demo-user-key")
AGENT_KEY = os.getenv("AGENT_KEY", "demo-agent-key")
AGENT_ID = os.getenv("AGENT_ID")


def call(method, path, body=None, key=AGENT_KEY):
    """Returns (http_status, parsed_json_or_None)."""
    data = None if body is None else json.dumps(body).encode()
    headers = {"Content-Type": "application/json", "X-Api-Key": key}
    if AGENT_ID:
        headers["X-Agent-Id"] = AGENT_ID
    request = urllib.request.Request(BASE + path, data=data, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            status, text = response.status, response.read()
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read()
    except urllib.error.URLError:
        raise SystemExit(f"Can't reach {BASE}. Start the backend first (see README).")
    return status, (json.loads(text) if text else None)


def request_payment(token, merchant, rupees, key, item="general"):
    """The only thing an agent can do: ASK for a payment. Java decides."""
    return call("POST", "/api/agent/payments", {
        "permissionToken": token, "idempotencyKey": key,
        "merchant": merchant, "item": item, "amountPaise": round(rupees * 100)})
