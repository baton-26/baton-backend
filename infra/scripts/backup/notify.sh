#!/bin/sh
# PostgreSQL의 archiver가 한 파일씩 실행한다. 호스트의 S3 확인 전까지 원본을 재활용하지 않는다.
set -eu
umask 077
cd "$PGDATA"
sum=$(sha256sum "$1" | cut -d ' ' -f 1)
test "$#" = 2 && test -n "$sum"
queue=/var/lib/postgresql/baton-archive
printf '%s %s\n' "$2" "$sum" > "$queue/request.tmp"
mv "$queue/request.tmp" "$queue/request"

# 재시작에 남은 확인 파일은 이름과 내용이 모두 같을 때만 유효하다.
i=0
while [ "$i" -lt 180 ]; do
    if cmp -s "$queue/request" "$queue/ack"; then
        rm -f "$queue/request" "$queue/ack"
        exit 0
    fi
    i=$((i + 1))
    sleep 1
done
# 실패를 성공으로 바꾸지 않는다. PostgreSQL이 요청을 다시 실행한다.
exit 1
