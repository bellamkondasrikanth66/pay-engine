#!/bin/sh
# Starts Redis with one restricted login. The gateway keeps its rate limits here and nothing else.
set -eu

# Read from standard input, so that no password appears in a file or in the list of processes.
password_hash=$(printf '%s' "$REDIS_PASSWORD" | sha256sum | cut -d ' ' -f 1)
exec redis-server - <<CONFIG
# Rate limits are worthless after a few minutes, so nothing is written to disk. After a restart
# every client starts with a full quota.
save ""
appendonly no

# Removing a key would give its client a new quota. If the memory is full, Redis refuses to
# write instead, and the gateway then refuses requests.
maxmemory ${REDIS_MAX_MEMORY:-32mb}
maxmemory-policy noeviction
maxclients 200

user default off
user $REDIS_USER on #$password_hash ~payengine:rate-limit:* resetchannels -@all +ping +info +eval +evalsha +time +hmget +hset +pexpire +client|setinfo +client|setname
CONFIG
