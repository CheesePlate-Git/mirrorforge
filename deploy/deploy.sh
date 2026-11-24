#!/usr/bin/env bash
# Builds MirrorForge and puts the mods where they belong:
#   MirrorLink   -> survival server  (mods/ over SFTP)
#   MirrorForge  -> mirror server    (mods/ over SFTP)
#   Mirrormatica -> local client     (CLIENT_MODS_DIR)
# Old versions of the same mod are removed first. Settings: deploy/deploy.conf.
#
# Usage: deploy/deploy.sh [--no-build] [--servers-only|--client-only] [--no-restart] [--dry-run]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONF="$ROOT/deploy/deploy.conf"

build=1 servers=1 client=1 restart=1 dry=0
for arg in "$@"; do
	case "$arg" in
		--no-build) build=0 ;;
		--servers-only) client=0 ;;
		--client-only) servers=0 ;;
		--no-restart) restart=0 ;;
		--dry-run) dry=1 ;;
		-h|--help) sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
		*) echo "Unknown option: $arg" >&2; exit 2 ;;
	esac
done

if [[ ! -f "$CONF" ]]; then
	echo "Missing $CONF – copy deploy/deploy.conf.example and fill it in." >&2
	exit 1
fi
SSH_KEY="" PANEL_URL="" API_KEY="" CLIENT_MODS_DIR=""
# shellcheck source=deploy.conf.example
source "$CONF"

version="$(sed -n 's/^mod_version=//p' "$ROOT/gradle.properties")"
# Jars are named <mod>-<mod_version>+<minecraft_version>.jar.
version="$version+$(sed -n 's/^minecraft_version=//p' "$ROOT/gradle.properties")"
link_jar="$ROOT/mirrorlink/build/libs/mirrorlink-$version.jar"
forge_jar="$ROOT/mirrorforge/build/libs/mirrorforge-$version.jar"
client_jar="$ROOT/mirrormatica/build/libs/mirrormatica-$version.jar"

run() {
	if (( dry )); then echo "[dry-run] $*"; else "$@"; fi
}

if (( build )); then
	echo "==> Building $version"
	run "$ROOT/gradlew" -p "$ROOT" build -x test --quiet
fi

for jar in "$link_jar" "$forge_jar" "$client_jar"; do
	[[ -f "$jar" ]] || (( dry )) || { echo "Missing $jar (build first)." >&2; exit 1; }
done

# upload <server id> <label> <mod name> <jar>
upload() {
	local id="$1" label="$2" mod="$3" jar="$4"
	local target="$SFTP_USER.$id@$SFTP_HOST"
	local opts=(-P "$SFTP_PORT" -o StrictHostKeyChecking=accept-new -o LogLevel=ERROR)
	if [[ -n "$SSH_KEY" ]]; then
		opts+=(-i "$SSH_KEY" -o IdentitiesOnly=yes -o BatchMode=yes)
	else
		opts+=(-o PreferredAuthentications=password,keyboard-interactive -o PubkeyAuthentication=no)
	fi
	echo "==> $label: $mod-$version.jar -> $target:mods/"
	[[ -n "$SSH_KEY" ]] || echo "    Password for $label is your panel password."
	if (( dry )); then
		echo "[dry-run] sftp ${opts[*]} $target: rm mods/$mod-*.jar; put $(basename "$jar")"
		return
	fi
	# Commands come from stdin (not -b) so OpenSSH may still ask for a password.
	# A leading '-' lets sftp carry on when there is no old jar to remove.
	local listing
	listing="$(sftp "${opts[@]}" "$target" <<EOF
-rm mods/$mod-*.jar
put "$jar" mods/$mod-$version.jar
ls -1 mods
EOF
)"
	if ! grep -qx "mods/$mod-$version.jar\|$mod-$version.jar" <<<"$listing"; then
		echo "    Upload to $label failed. sftp said:" >&2
		echo "$listing" | tail -n 20 >&2
		exit 1
	fi
	local others
	others="$(grep -xE "(/?mods/)?$mod-[^/ ]*\.jar" <<<"$listing" | grep -v "$mod-$version.jar" || true)"
	[[ -z "$others" ]] || echo "    Warning: other $mod jars still there: $others"
	echo "    done"
}

# power <server id> <label> <signal>
power() {
	local id="$1" label="$2" signal="$3"
	echo "==> $label: $signal"
	run curl -fsS -X POST "${PANEL_URL%/}/api/client/servers/$id/power" \
		-H "Authorization: Bearer $API_KEY" \
		-H "Accept: Application/vnd.pterodactyl.v1+json" \
		-H "Content-Type: application/json" \
		-d "{\"signal\":\"$signal\"}" >/dev/null
}

if (( servers )); then
	# Both server mods share the link protocol, so they always go out together.
	upload "$MIRROR_ID" "Mirror" mirrorforge "$forge_jar"
	upload "$SURVIVAL_ID" "Survival" mirrorlink "$link_jar"

	if (( restart )) && [[ -n "$API_KEY" && -n "$PANEL_URL" ]]; then
		# Mirror first, so it is listening when survival connects.
		power "$MIRROR_ID" "Mirror" restart
		power "$SURVIVAL_ID" "Survival" restart
	else
		echo "==> Restart both servers to load $version (mirror first)."
	fi
fi

if (( client )); then
	if [[ -z "$CLIENT_MODS_DIR" ]]; then
		echo "==> No CLIENT_MODS_DIR set, skipping client."
	elif [[ ! -d "$CLIENT_MODS_DIR" ]]; then
		echo "Client mods folder not found: $CLIENT_MODS_DIR" >&2
		exit 1
	else
		echo "==> Client: mirrormatica-$version.jar -> $CLIENT_MODS_DIR"
		for old in "$CLIENT_MODS_DIR"/mirrormatica-*.jar; do
			if [[ -e "$old" && "$(basename "$old")" != "mirrormatica-$version.jar" ]]; then
				run rm -f "$old"
			fi
		done
		run cp "$client_jar" "$CLIENT_MODS_DIR/"
		if compgen -G "$CLIENT_MODS_DIR/syncmatica-*.jar" >/dev/null; then
			echo "    Note: Syncmatica is still installed there; shared placements will show twice."
		fi
	fi
fi

echo "==> Finished"
