#!/usr/bin/env bash
set -euo pipefail

port="${PORT:-3000}"
exec 3<>"/dev/tcp/127.0.0.1/${port}"
printf 'GET /actuator/health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
response="$(cat <&3)"
grep -q '"status":"UP"' <<<"${response}"
