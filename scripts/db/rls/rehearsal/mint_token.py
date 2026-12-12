#!/usr/bin/env python3
"""Signs a test login for the REHEARSAL application only.

The rehearsal application is started with JWT_SECRET set to a throw-away value; export the
same value as TEST_JWT here. It cannot sign anything a real environment accepts: it only
knows the throw-away value you give it. Never export a real secret as TEST_JWT.

  TEST_JWT=<secret> mint_token.py <username> <role> [company-code|-] [investor-id]
"""
import base64, hashlib, hmac, json, os, sys, time

key = os.environ["TEST_JWT"].encode()
b64 = lambda raw: base64.urlsafe_b64encode(raw).rstrip(b"=")
claims = {"sub": sys.argv[1], "role": sys.argv[2], "iat": int(time.time()), "exp": int(time.time()) + 3600}
if len(sys.argv) > 3 and sys.argv[3] != "-":
    claims["companyId"] = sys.argv[3]
if len(sys.argv) > 4:
    claims["investorScope"] = sys.argv[4]
head = b64(json.dumps({"alg": "HS256", "typ": "JWT"}).encode())
body = b64(json.dumps(claims).encode())
print((head + b"." + body + b"." + b64(hmac.new(key, head + b"." + body, hashlib.sha256).digest())).decode())
