import base64
import json
from pathlib import Path
import ssl
import subprocess
from urllib.request import Request, urlopen


SERVICE_ACCOUNT = Path("/var/run/secrets/kubernetes.io/serviceaccount")
PRIVATE_SECRET = "shop-jwt-private"
PUBLIC_SECRET = "shop-jwt-public"


def request_secret(name, patch=None):
    namespace = (SERVICE_ACCOUNT / "namespace").read_text().strip()
    token = (SERVICE_ACCOUNT / "token").read_text().strip()
    headers = {"Authorization": f"Bearer {token}"}
    if patch is not None:
        headers["Content-Type"] = "application/json-patch+json"
    request = Request(
        f"https://kubernetes.default.svc/api/v1/namespaces/{namespace}/secrets/{name}",
        data=json.dumps(patch).encode() if patch is not None else None,
        headers=headers,
        method="PATCH" if patch is not None else "GET",
    )
    context = ssl.create_default_context(cafile=str(SERVICE_ACCOUNT / "ca.crt"))
    with urlopen(request, context=context, timeout=15) as response:
        return json.load(response)


def store_key(name, secret, filename, value):
    data = dict(secret.get("data") or {})
    data[filename] = value
    request_secret(name, [
        {"op": "test", "path": "/metadata/resourceVersion", "value": secret["metadata"]["resourceVersion"]},
        {"op": "add", "path": "/data", "value": data},
    ])


def openssl(*args, key=None):
    return subprocess.run(
        ["openssl", *args], input=key, capture_output=True, check=True, timeout=30
    ).stdout


def main():
    private = request_secret(PRIVATE_SECRET)
    public = request_secret(PUBLIC_SECRET)
    private_key = (private.get("data") or {}).get("private.der")
    public_key = (public.get("data") or {}).get("public.der")

    if private_key is None:
        if public_key is not None:
            raise RuntimeError("Public key exists but the private key is missing")
        pem = openssl("genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048")
        der = openssl("pkcs8", "-topk8", "-nocrypt", "-outform", "DER", key=pem)
        private_key = base64.b64encode(der).decode()
        store_key(PRIVATE_SECRET, private, "private.der", private_key)

    der = base64.b64decode(private_key, validate=True)
    expected = base64.b64encode(
        openssl("pkey", "-inform", "DER", "-pubout", "-outform", "DER", key=der)
    ).decode()
    if public_key is None:
        store_key(PUBLIC_SECRET, public, "public.der", expected)
    elif public_key != expected:
        raise RuntimeError("The existing JWT keys do not match")

    print("JWT key pair is ready")


if __name__ == "__main__":
    main()
