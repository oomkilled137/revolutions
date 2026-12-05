#!/bin/bash
# Container health check: GET /health on localhost, healthy on HTTP 200. Bash's /dev/tcp keeps
# curl out of the image.
exec 3<>/dev/tcp/127.0.0.1/"${PORT:-8080}" || exit 1
printf 'GET /health HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
read -r -t 5 status <&3 || exit 1
[[ "$status" == *" 200 "* ]]
