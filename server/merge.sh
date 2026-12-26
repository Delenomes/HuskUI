#!/bin/sh
D=/var/lib/containerlogger
M="$D/merged"
mkdir -p "$M" "$D/incoming_spots"
STATUS=0

rm -f "$M/collective.json.new"
set -- "$D/incoming" -o "$M/collective.json.new" --csv "$M/report.csv" \
       --models-in "$M/container_models.json" --models-out "$M/container_models.json" "$@"
[ -f "$M/collective.json" ] && set -- "$@" --base "$M/collective.json"
[ -f "$M/container_aliases.json" ] && set -- "$@" --aliases "$M/container_aliases.json"
[ -f "$M/collective_rules.json" ] && set -- "$@" --rules "$M/collective_rules.json"
if python3 /opt/containerlogger/merge_loot.py "$@" && [ -f "$M/collective.json.new" ]; then
    mv "$M/collective.json.new" "$M/collective.json"
else
    echo "loot merge failed or wrote nothing, keeping the previous collective.json" >&2
    STATUS=1
fi

EXTRA=""
[ -f "$M/container_spots_seed.json" ] && EXTRA="--seed $M/container_spots_seed.json"
[ -f "$M/bosses.json" ] && EXTRA="$EXTRA --bosses $M/bosses.json"
rm -f "$M/container_spots.json.new"
if python3 /opt/containerlogger/merge_spots.py --in "$D/incoming_spots" --out "$M/container_spots.json.new" $EXTRA; then
    mv "$M/container_spots.json.new" "$M/container_spots.json"
else
    echo "spots merge failed, keeping the previous container_spots.json" >&2
    STATUS=1
fi
exit $STATUS
