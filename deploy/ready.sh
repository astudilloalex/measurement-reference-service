#!/bin/bash
set -eu
exec 3<>/dev/tcp/127.0.0.1/9000
printf 'GET /q/health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
read -r -t 3 protocol status _ <&3
[[ $protocol == HTTP/* && $status == 200 ]]
