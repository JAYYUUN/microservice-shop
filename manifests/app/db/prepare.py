import base64
import json
import os
from pathlib import Path
import secrets
import ssl
from urllib.request import Request, urlopen

SERVICES = ("auth", "inventory", "notification", "order", "product")
INTERNAL_CALLS = ("inventory", "order", "product")
WORK = Path("/bootstrap")
SERVICE_ACCOUNT = Path("/var/run/secrets/kubernetes.io/serviceaccount")


def request_secret(name, patch=None):
    # Job의 Kubernetes 서비스 계정으로 지정된 Secret을 읽거나 갱신한다.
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


def decoded_data(secret):
    return {key: base64.b64decode(value).decode() for key, value in (secret.get("data") or {}).items()}


def store_if_changed(name, secret, values):
    encoded = {key: base64.b64encode(value.encode()).decode() for key, value in values.items()}
    if encoded == (secret.get("data") or {}):
        return
    # 처음 조회한 뒤 Secret이 바뀌었으면 갱신을 거절해 다른 작업의 변경을 보존한다.
    request_secret(name, [
        {"op": "test", "path": "/metadata/resourceVersion", "value": secret["metadata"]["resourceVersion"]},
        {"op": "add", "path": "/data", "value": encoded},
    ])


def main():
    # AWS CLI 컨테이너가 받은 관리자 정보를 psql이 읽을 수 있는 파일로 넘긴다.
    os.umask(0o077)
    admin_file = WORK / "rds-admin.json"
    admin = json.loads(admin_file.read_text())
    for field in ("username", "password"):
        if not admin.get(field):
            raise RuntimeError(f"RDS administrator Secret is missing {field}")
        (WORK / f"admin-{field}").write_text(admin[field])
    admin_file.unlink()

    # 같은 RDS 호스트와 포트를 쓰고 URL 끝의 DB 이름과 접속 계정으로 서비스를 구분한다.
    host = os.environ["RDS_HOST"]
    port = int(os.environ["RDS_PORT"])
    existing = {service: request_secret(f"{service}-service-config") for service in SERVICES}
    configs = {service: decoded_data(secret) for service, secret in existing.items()}

    # 주문·재고·상품은 서로 일치하는 내부 호출 토큰을 사용한다.
    tokens = {
        configs[service]["ORDER_INTERNAL_TOKEN"]
        for service in INTERNAL_CALLS if configs[service].get("ORDER_INTERNAL_TOKEN")
    }
    if len(tokens) > 1:
        raise RuntimeError("Existing order, inventory and product internal tokens differ")
    internal_token = next(iter(tokens), None) or secrets.token_hex(24)

    for service, config in configs.items():
        database = f"eks_shop_{service}"
        url = f"jdbc:postgresql://{host}:{port}/{database}?sslmode=require"
        password = config.get("DB_PASSWORD")
        if any(key in config for key in ("DB_URL", "DB_USER", "DB_PASSWORD")):
            if config.get("DB_USER") != database or config.get("DB_URL") != url or not password:
                raise RuntimeError(f"Existing database settings differ for {service}")
        else:
            password = secrets.token_hex(24)

        config.update(DB_URL=url, DB_USER=database, DB_PASSWORD=password)
        if service in INTERNAL_CALLS:
            config["ORDER_INTERNAL_TOKEN"] = internal_token

    # DB를 만들기 전에 비밀번호를 저장하면 중간 실패 후에도 같은 값으로 다시 시도할 수 있다.
    for service, config in configs.items():
        store_if_changed(f"{service}-service-config", existing[service], config)
        (WORK / f"{config['DB_USER']}.password").write_text(config["DB_PASSWORD"])
        print(f"Database settings prepared for {service}", flush=True)


if __name__ == "__main__":
    main()
