#!/usr/bin/env python3
"""Disposable, private Docker smoke check. No Cloudflare token, route or public port."""
import ipaddress
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
DOCKER = ["docker", "--host", "unix:///var/run/docker.sock"]
HOST = "nimbo.example.test"  # Reserved example hostname; no DNS lookup is made.
PROJECT = "nimbo-proxy-check-" + secrets.token_hex(4)
PROBE_IMAGE = "python:3.12-alpine"  # Official Python image; used only for local HTTP probes.
CANDIDATE_NETS = tuple(map(ipaddress.ip_network, ("172.30.240.0/28", "172.30.240.16/28")))
ENV = {k: v for k, v in os.environ.items()
       if not k.startswith(("NIMBO_", "COMPOSE_", "DOCKER_"))}
ENV["COMPOSE_PARALLEL_LIMIT"] = "1"

COMMON_PROBE = r'''
import http.client, json, time
from http.cookies import SimpleCookie
from concurrent.futures import ThreadPoolExecutor
HOST = "nimbo.example.test"
WEB = "172.30.240.18"
def require(condition, message):
    if not condition: raise AssertionError(message)
def request(path="/", ip="192.0.2.12", proto="https", host=HOST, extra=None,
            method="GET", body=None, cookie=None, csrf=None):
    headers = {"Host": host}
    if ip is not None: headers["CF-Connecting-IP"] = ip
    if proto is not None: headers["X-Forwarded-Proto"] = proto
    if extra: headers.update(extra)
    if cookie: headers["Cookie"] = cookie
    if csrf: headers["X-CSRF-TOKEN"] = csrf
    if body is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(body)
    conn = http.client.HTTPConnection(WEB, 8080, timeout=10)
    try:
        conn.request(method, path, body=body, headers=headers)
        reply = conn.getresponse()
        return reply.status, dict((k.lower(), v) for k,v in reply.getheaders()), reply.read()
    finally: conn.close()
def status(path="/", **kwargs):
    return request(path, **kwargs)[0]
def session(ip, extra=None):
    code, headers, body = request("/api/auth/csrf", ip=ip,extra=extra)
    require(code == 200, "CSRF endpoint did not return 200")
    require("no-store" in headers.get("cache-control", ""), "API cache not disabled")
    jar = SimpleCookie()
    jar.load(headers.get("set-cookie",""))
    morsel = jar.get("NIMBO_SESSION")
    require(morsel and morsel["secure"] and morsel["httponly"]
            and morsel["samesite"].lower()=="strict" and not morsel["domain"]
            and morsel["path"]=="/", "Expected Secure, HttpOnly, Strict, host-only session cookie")
    token = json.loads(body).get("token")
    require(isinstance(token,str) and bool(token), "Missing CSRF token")
    # Credentials/tokens are never logged or printed; only used within this process.
    return "NIMBO_SESSION="+morsel.value, token
'''

UNTRUSTED = COMMON_PROBE + r'''
spoof={"Forwarded":"for=198.51.100.17;proto=https",
       "X-Forwarded-For":"198.51.100.17","X-Real-IP":"198.51.100.17"}
require(status(ip="198.51.100.17", extra=spoof)==403, "Untrusted TCP peer reached origin")
require(status("/api/auth/csrf",ip="198.51.100.17",extra=spoof)==403,
        "Untrusted peer reached API despite forged headers")
try:
    conn=http.client.HTTPConnection("172.30.240.3",8080,timeout=2)
    try:
        conn.request("GET","/auth/csrf")
        reply=conn.getresponse()
        reply.read()
        raise AssertionError("Ingress-only peer reached backend directly")
    finally: conn.close()
except (OSError, TimeoutError): pass
print("PASS: untrusted connector peer and direct API route rejected")
'''

TRUSTED = COMMON_PROBE + r'''
for attempt in range(75):
    try:
        if status("/api/auth/csrf",ip=f"198.51.100.{100+attempt}") == 200: break
    except OSError: pass
    time.sleep(1)
else: raise AssertionError("Private public-mode API did not become ready")

require(status(ip=None)==400, "Missing real client IP accepted")
require(status(ip="not-an-ip")==400, "Malformed real client IP accepted")
require(status(ip="198.51.100.2,198.51.100.3")==400, "Multiple real IPs accepted")
require(status(proto="http")==403, "Plaintext visitor scheme accepted")
require(status(proto=None)==403, "Missing visitor scheme accepted")
require(status(host="wrong.example.test")==421, "Incorrect Host accepted")
code, headers, _ = request()
require(code==200,"Current React production shell unavailable")
require("max-age=" in headers.get("strict-transport-security",""),"HSTS missing")
csp=headers.get("content-security-policy","")
require("script-src 'self'" in csp and "style-src-attr 'unsafe-inline'" in csp
        and "img-src 'self' data: blob:" in csp and "frame-ancestors 'none'" in csp,
        "Production CSP missing required constraints/capabilities")
require("camera=(self)" in headers.get("permissions-policy",""), "Camera policy incompatible")
require("no-store" in headers.get("cache-control",""), "HTML shell not protected from caching")
print("PASS: exact host, HTTPS, real-IP presence and security headers")

# Positive and negative end-to-end checks through the actual hardened proxy.
# Test accounts live only in the disposable PostgreSQL database; never print secrets.
import uuid
password = "Ficticio42!"
pin = "246810"
def secure_session_cookie(headers):
    jar = SimpleCookie()
    jar.load(headers.get("set-cookie", ""))
    m = jar.get("NIMBO_SESSION")
    require(m and m["secure"] and m["httponly"] and m["samesite"].lower() == "strict"
            and not m["domain"] and m["path"] == "/", "Login cookie security incorrect")
    return "NIMBO_SESSION=" + m.value

def enroll(ip, name):
    old_cookie, initial_csrf = session(ip)
    email = "proxy-" + uuid.uuid4().hex[:12] + "@nimbo.test"
    code, headers, raw = request("/api/auth/register", ip=ip, cookie=old_cookie, csrf=initial_csrf,
        method="POST", body={"email":email,"holderName":name,"password":password,"passwordConfirmation":password})
    try: error_code=json.loads(raw).get("code")
    except (ValueError, AttributeError): error_code=None
    require(code == 201, "Valid registration failed through public-mode proxy: " + str(code) + " " + str(error_code))
    new_cookie = secure_session_cookie(headers)
    require(new_cookie != old_cookie, "Registration did not rotate session ID")
    acct = json.loads(raw)["accountId"]
    require(status("/api/auth/me",ip=ip,cookie=old_cookie)==401, "Old anonymous cookie stayed active")
    code, _, raw = request("/api/auth/csrf", ip=ip, cookie=new_cookie)
    require(code==200,"Could not refresh CSRF after registration")
    token=json.loads(raw)["token"]
    code, _, raw = request("/api/auth/me", ip=ip, cookie=new_cookie)
    require(code==200 and json.loads(raw)["accountId"]==acct,"Logged-in session mismatch")
    return acct, new_cookie, token

def authenticated(path, who, expected=200, method="GET", body=None, extra=None, use_csrf=True):
    ip, account, cookie, token = who
    if method != "GET": time.sleep(0.6)
    code, _, raw = request(path, ip=ip, method=method, body=body, extra=extra, cookie=cookie,
                           csrf=token if use_csrf else None)
    require(code == expected, "Unexpected status for " + method + " " + path.split("?")[0].split("/")[-1]
            + ": expected " + str(expected) + ", got " + str(code))
    try: return json.loads(raw) if raw else None
    except (ValueError, TypeError): return None

alice=("192.0.2.51",*enroll("192.0.2.51","Lia Cirro"))
bob=("192.0.2.52",*enroll("192.0.2.52","Nina Brisa"))
aa,bb=alice[1],bob[1]
base_a="/api/accounts/"+aa; base_b="/api/accounts/"+bb
bal_a=authenticated(base_a,alice); bal_b=authenticated(base_b,bob)
require(50000<=bal_a<=3000000 and 50000<=bal_b<=3000000,"Opening balance outside simulation limits")
authenticated(base_b,alice,403)
authenticated(base_b+"/statement/page",alice,403)
authenticated(base_a+"/statement",alice,410)
authenticated(base_a+"/statement/page",alice)
authenticated(base_a+"/credit",alice)
security=authenticated(base_a+"/security",alice)
require(security["device"]["enabled"] and security["device"]["rpId"]==HOST,"WebAuthn RP mismatch")
authenticated(base_a+"/pix-keys/random",alice,403,method="POST",body={},use_csrf=False)
authenticated(base_a+"/deposits",alice,422,method="POST",body={"amountCents":1000})
key=authenticated(base_b+"/pix-keys/random",bob,201,method="POST",body={})
require(key["type"]=="RANDOM" and "accountId" not in key,"Unexpected Pix key data exposure")
route=base_a+"/pix/recipient?type=RANDOM&key="+key["value"]
recipient=authenticated(route,alice)
require(recipient["keyId"]==key["keyId"] and "accountId" not in recipient,"Pix lookup exposed another account")
authenticated(base_a+"/security/pin",alice,201,method="POST",body={"pin":pin,"pinConfirmation":pin})
payload={"key":key["value"],"keyType":"RANDOM","keyId":key["keyId"],"amountCents":4200,"description":"Teste ficticio"}
operation={**payload,"type":"PIX"}
# Incorrect/missing PIN authorization cannot debit any simulated funds.
authenticated(base_a+"/pix/transfers",alice,401,method="POST",body=payload,extra={"Idempotency-Key":str(uuid.uuid4())})
require(authenticated(base_a,alice)==bal_a,"Unauthorized Pix changed the balance")
auth=authenticated(base_a+"/security/authorizations",alice,201,method="POST",body={"pin":pin,"operation":operation})
headers={"X-Nimbo-Authorization":auth["token"],"Idempotency-Key":str(uuid.uuid4())}
receipt=authenticated(base_a+"/pix/transfers",alice,200,method="POST",body=payload,extra=headers)
repeat=authenticated(base_a+"/pix/transfers",alice,200,method="POST",body=payload,extra=headers)
require(receipt["transactionId"]==repeat["transactionId"],"Idempotent retry generated a new transaction")
require(authenticated(base_a,alice)==bal_a-4200 and authenticated(base_b,bob)==bal_b+4200,
        "Pix must debit once and credit the intended recipient once")
authenticated("/api/auth/logout",alice,204,method="POST")
require(status("/api/auth/me",ip=alice[0],cookie=alice[2])==401,"Logout did not invalidate the session")
print("PASS: real registration, session rotation, CSRF, account isolation, WebAuthn RP, Pix authorization, idempotency and logout")
time.sleep(3)

# One-click guest flow: distinct credentials-free sessions, isolated ledger, shared limits.
from datetime import datetime, timezone

def enroll_guest(ip):
    old_cookie, initial_csrf = session(ip)
    code, headers, raw = request("/api/auth/guest", ip=ip, cookie=old_cookie, csrf=initial_csrf, method="POST", body={})
    require(code==201,"Guest start failed: " + str(code))
    new_cookie=secure_session_cookie(headers)
    require(new_cookie!=old_cookie,"Guest login did not rotate the session")
    user=json.loads(raw)
    require("password" not in user and "guestExpiresAt" in user,"Guest response must not contain sign-in credentials")
    expires=datetime.fromisoformat(user["guestExpiresAt"].replace("Z","+00:00"))
    require(1700 < (expires-datetime.now(timezone.utc)).total_seconds() <= 1810,"Guest absolute expiry not 30 minutes")
    require(status("/api/auth/me",ip=ip,cookie=old_cookie)==401,"Old anonymous cookie remained active")
    code,_,raw=request("/api/auth/csrf",ip=ip,cookie=new_cookie)
    require(code==200,"Guest CSRF renewal failed")
    return ip,user["accountId"],new_cookie,json.loads(raw)["token"]

guest_a=enroll_guest("192.0.2.61"); guest_b=enroll_guest("192.0.2.62")
require(guest_a[1]!=guest_b[1],"Guest visitors share an account")
guest_path="/api/accounts/"+guest_a[1]
authenticated("/api/accounts/"+guest_b[1]+"/statement/page",guest_a,403)
opening=authenticated(guest_path,guest_a)
require(50000<=opening<=3000000,"Guest opening deposit outside simulation")
authenticated(guest_path+"/pix-keys",guest_a,422,method="POST",body={"key":"other@nimbo.test","type":"EMAIL"})
authenticated(guest_path+"/pix-keys/random",guest_a,201,method="POST",body={})
recipient=authenticated("/api/pix/demo-recipients",guest_a,201,method="POST",body={})
guest_key=next(k for k in recipient["keys"] if k["type"]=="RANDOM")
lookup="/pix/recipient?type=RANDOM&key="+guest_key["value"]
authenticated(guest_path+lookup,guest_a)
authenticated("/api/accounts/"+guest_b[1]+lookup,guest_b,422)
authenticated("/api/accounts/"+bob[1]+lookup,bob,422)
authenticated(guest_path+"/security/pin",guest_a,201,method="POST",body={"pin":pin,"pinConfirmation":pin})
guest_pix={"key":guest_key["value"],"keyType":"RANDOM","keyId":guest_key["keyId"],"amountCents":100,"description":"Demo temporaria"}
grant=authenticated(guest_path+"/security/authorizations",guest_a,201,method="POST",body={"pin":pin,"operation":{**guest_pix,"type":"PIX"}})
authenticated(guest_path+"/pix/transfers",guest_a,200,method="POST",body=guest_pix,extra={"X-Nimbo-Authorization":grant["token"],"Idempotency-Key":str(uuid.uuid4())})
require(authenticated(guest_path,guest_a)==opening-100,"Guest Pix did not debit its own account")
# Reserve remains private and conserves the guest's funds through the public-mode proxy.
reserve=guest_path+"/reserve"
before=opening-100
require(authenticated(reserve,guest_a)=={"availableCents":before,"reservedCents":0},"Unexpected initial reserve")
authenticated("/api/accounts/"+guest_b[1]+"/reserve",guest_a,403)
require(status(reserve,ip=guest_a[0])==401,"Anonymous reserve read accepted")
reserve_amount={"amountCents":500}
authenticated(reserve+"/saves",guest_a,403,method="POST",body=reserve_amount,use_csrf=False,
              extra={"Idempotency-Key":str(uuid.uuid4())})
authenticated(reserve+"/saves",guest_a,401,method="POST",body=reserve_amount,
              extra={"Idempotency-Key":str(uuid.uuid4())})
require(authenticated(reserve,guest_a)=={"availableCents":before,"reservedCents":0},"Unauthorized reserve changed funds")
time.sleep(4)
reserve_grant=authenticated(guest_path+"/security/authorizations",guest_a,201,method="POST",
                            body={"pin":pin,"operation":{"type":"RESERVE_SAVE",**reserve_amount}})
reserve_headers={"X-Nimbo-Authorization":reserve_grant["token"],"Idempotency-Key":str(uuid.uuid4())}
saved=authenticated(reserve+"/saves",guest_a,200,method="POST",body=reserve_amount,extra=reserve_headers)
replayed=authenticated(reserve+"/saves",guest_a,200,method="POST",body=reserve_amount,extra=reserve_headers)
require(saved["transactionId"]==replayed["transactionId"],"Reserve request repeated the movement")
require(authenticated(reserve,guest_a)=={"availableCents":before-500,"reservedCents":500},"Save failed conservation")
redeem_amount={"amountCents":200}
redeem_grant=authenticated(guest_path+"/security/authorizations",guest_a,201,method="POST",
                            body={"pin":pin,"operation":{"type":"RESERVE_REDEEM",**redeem_amount}})
authenticated(reserve+"/redemptions",guest_a,200,method="POST",body=redeem_amount,
              extra={"X-Nimbo-Authorization":redeem_grant["token"],"Idempotency-Key":str(uuid.uuid4())})
require(authenticated(reserve,guest_a)=={"availableCents":before-300,"reservedCents":300},"Redemption failed conservation")
print("PASS: reserve isolation, CSRF, PIN, idempotency and balance conservation")
authenticated("/api/auth/logout",guest_a,204,method="POST")
require(status("/api/auth/me",ip=guest_a[0],cookie=guest_a[2])==401,"Guest logout did not revoke its session")
print("PASS: one-click guest access, 30-minute expiry, private session, isolated Pix and guest logout")
time.sleep(4)

# Backend test-only login quota tightened to 2 failed attempts per client.
# Both real client IPs send the SAME fake forwarding header. Only one IP must be blocked.
spoof={"Forwarded":"for=203.0.113.55;proto=http", "X-Forwarded-For":"203.0.113.55",
       "X-Real-IP":"203.0.113.55", "True-Client-IP":"203.0.113.55",
       "X-Forwarded-Host":"wrong.example.test","X-Forwarded-Port":"80"}
a="192.0.2.10"; b="192.0.2.11"
cookie_a, csrf_a = session(a,spoof)
require(status("/api/auth/me",ip=a,cookie=cookie_a)==401,"Anonymous session authenticated")
def login(ip,cookie,csrf,email,extra):
    code,_,body=request("/api/auth/login",ip=ip,extra=extra,method="POST",
                        body={"email":email,"password":"FictitiousOnly42!"},cookie=cookie,csrf=csrf)
    try: err=json.loads(body).get("code")
    except (ValueError, AttributeError): err=None
    return code,err
for n in range(2):
    require(login(a,cookie_a,csrf_a,f"proxycheck{n}@nimbo.com",spoof)[0]==401,
            "Expected backend failed login; credentials/header forwarding may be broken")
other_spoof={**spoof,"X-Forwarded-For":"203.0.113.99","X-Real-IP":"203.0.113.99"}
require(login(a,cookie_a,csrf_a,"proxycheck2@nimbo.com",other_spoof)==(429,"LOGIN_THROTTLED"),
        "Actual backend client quota could be bypassed using a different forged header")
cookie_b, csrf_b=session(b,spoof)
require(login(b,cookie_b,csrf_b,"proxycheck3@nimbo.com",spoof)[0]==401,
        "Different real client shares backend login quota; trusted proxy chain is wrong")
# Also confirm IPv6 reaches the proxy with the normalized real client address.
require(status(ip="2001:db8::10")==200, "Trusted IPv6 client rejected")
print("PASS: Secure host-only session, CSRF, sanitized headers and independent backend client limits")

# CSRF session allocation must have a separate limit, not just the API-wide budget.
blocked=False
for _ in range(18):
    result=status("/api/auth/csrf",ip="192.0.2.30")
    if result==429: blocked=True; break
    require(result==200,"Unexpected CSRF status")
require(blocked, "Per-client anonymous CSRF allocation limit did not fire")
require(status("/api/auth/csrf",ip="192.0.2.31")==200,"Other client consumed CSRF quota")
print("PASS: separate anonymous CSRF allocation budget")

time.sleep(2)
blocked=False
for _ in range(50):
    result=status("/api/auth/me",ip="192.0.2.40")
    if result==429: blocked=True; break
    require(result==401,"Unexpected API status")
require(blocked,"Per-client API rate limiter did not fire")
require(status("/api/auth/me",ip="192.0.2.41")==401,"Other client consumed per-IP rate budget")
print("PASS: proxy per-client API rate limit")

# Every request uses a different IP: therefore any limit response is an aggregate
# rate or connection cap, not one client's rate/concurrency quota.
time.sleep(3)
with ThreadPoolExecutor(max_workers=32) as pool:
    results=list(pool.map(lambda n: status("/api/auth/me",ip=f"2001:db8:1::{n:x}"),range(1,121)))
require(429 in results and all(s in (401,429) for s in results),
        "Aggregate API rate/concurrency budget did not return 429")
require(401 in results,"Aggregate limit rejected all distinct clients")
print(f"PASS: aggregate API limits ({results.count(429)} rejected, {results.count(401)} admitted)")
'''

def run(args, *, capture=False, input_text=None, check=True):
    return subprocess.run(args, cwd=ROOT, env=ENV, text=True,
                          input=input_text, check=check,
                          stdout=subprocess.PIPE if capture else None,
                          stderr=subprocess.PIPE if capture else None)

def check_routes():
    ids = run(DOCKER + ["network", "ls", "-q"], capture=True).stdout.split()
    existing = []
    if ids:
        for network in json.loads(run(DOCKER+["network","inspect",*ids],capture=True).stdout):
            for config in (network.get("IPAM") or {}).get("Config") or []:
                if config.get("Subnet"):
                    existing.append(ipaddress.ip_network(config["Subnet"],strict=False))
    routes = json.loads(run(["ip","-j","-4","route","show","table","all"],capture=True).stdout)
    for route in routes:
        if route.get("dst") and route["dst"] != "default":
            existing.append(ipaddress.ip_network(route["dst"],strict=False))
    if any(a.version==b.version and a.overlaps(b) for a in CANDIDATE_NETS for b in existing):
        raise SystemExit("ABORT: planned test networks overlap an existing Docker/host route.")

def verify_model(model):
    assert model["name"] == PROJECT, "Unexpected project identity"
    services = model["services"]
    assert set(services) == {"backend","postgres","web"}, "Unexpected connector/service"
    assert all(not x.get("ports") for x in services.values()), "Host port publication detected"
    assert set(services["backend"]["networks"]) == {"application","database"}
    assert set(services["postgres"]["networks"]) == {"database"}
    assert set(services["web"]["networks"]) == {"application","ingress"}
    assert all(n.get("internal") for n in model["networks"].values())
    assert services["backend"]["environment"]["NIMBO_COOKIE_SECURE"]=="true"
    assert services["backend"]["environment"]["NIMBO_DEMO_PUBLIC_MODE"]=="true"
    assert all(v.get("name","").startswith(PROJECT+"_") for v in model["volumes"].values())

def main():
    if not sys.platform.startswith("linux"):
        raise SystemExit("Run this disposable Docker test on the Ubuntu host.")
    if run(DOCKER+["info"],capture=True,check=False).returncode:
        raise SystemExit("Docker socket not accessible. Request user authorization for the local run.")
    check_routes()
    # Random project name and fresh Docker volume; no access to the running private service.
    with tempfile.TemporaryDirectory(prefix="nimbo-proxy-check-") as directory:
        tmp = Path(directory)
        env_path = tmp / "test.env"
        env_path.write_text("NIMBO_RELEASE_DB_PASSWORD="+secrets.token_hex(32)
                           +"\nNIMBO_RELEASE_DB_USER=nimbo_demo\nNIMBO_PUBLIC_HOST="+HOST+"\n")
        env_path.chmod(0o600)
        compose = DOCKER+["compose","--project-name",PROJECT,"--env-file",str(env_path),
                          "-f",str(ROOT/"compose.release.yaml"),"-f",str(ROOT/"deploy/compose.public.yaml")]
        model = json.loads(run(compose+["config","--format","json"],capture=True).stdout)
        verify_model(model)
        # Test-only stricter per-client throttle proves the real backend sees two IPs,
        # without sending dozens of expensive BCrypt requests. It does NOT weaken hash
        # cost, quotas, cookie security, or otherwise enable production test fixtures.
        override = tmp/"test-override.json"
        command = [*model["services"]["backend"]["command"], "--nimbo.auth.max-failed-logins-per-client=2"]
        override.write_text(json.dumps({"services":{"backend":{"command":command}}}))
        compose += ["-f",str(override)]
        resolved = json.loads(run(compose+["config","--format","json"],capture=True).stdout)
        verify_model(resolved)
        assert "--nimbo.auth.max-failed-logins-per-client=2" in resolved["services"]["backend"]["command"]
        ingress = resolved["networks"]["ingress"]["name"]
        names = []
        started = False
        try:
            print("Creating isolated disposable test project; no connector/public port.",flush=True)
            started = True
            run(compose+["up","-d","--build"])
            for service in ("postgres","backend","web"):
                container=run(compose+["ps","-q",service],capture=True).stdout.strip()
                assert container, "Service not running"
                ports=run(DOCKER+["inspect","--format","{{json .HostConfig.PortBindings}}",container],
                          capture=True).stdout
                assert not json.loads(ports), "Host port publication detected at runtime"
            run(compose+["exec","-T","web","nginx","-t"])
            for suffix, address in (("trusted","172.30.240.19"),("untrusted","172.30.240.20")):
                name=f"{PROJECT}-{suffix}"
                run(DOCKER+["run","-d","--pull=missing","--name",name,"--network",ingress,
                            "--ip",address,"--memory","128m","--cpus","1","--pids-limit","128",
                            "--cap-drop","ALL","--security-opt","no-new-privileges:true",
                            PROBE_IMAGE,"python","-c","import time; time.sleep(900)"])
                names.append(name)
            run(DOCKER+["exec","-i",names[1],"python","-"],input_text=UNTRUSTED)
            run(DOCKER+["exec","-i",names[0],"python","-"],input_text=TRUSTED)
            print("PASS: public-mode Docker verification, locally and without a tunnel.",flush=True)
        finally:
            for name in names:
                run(DOCKER+["rm","-f",name],check=False)
            if started:
                # Intentional cleanup of ONLY this freshly generated test project's
                # disposable database volume; never the private/public demo project.
                run(compose+["down","--volumes"],check=False)
                print("Disposable test project cleanup requested.",flush=True)

if __name__=="__main__":
    main()
