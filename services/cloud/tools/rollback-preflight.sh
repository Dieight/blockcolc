# Inlined in deploy.py's remote script. $release is the staged new release;
# $old is the rollback target. Only a successful check may switch releases.
rollback_compatible() {
  sudo -n -u blockcolc-cloud /opt/blockcolc-node/bin/node "$release/src/check-rollback.mjs" \
    /var/lib/blockcolc-cloud/cloud.db "$old"
}

stop_for_rollback() {
  if ! rollback_compatible; then
    echo "Keeping the selected release and live database. Follow the workspace recovery procedure." >&2
    return 1
  fi
  # The new server can finish migrating between the first check and stop.
  # Fence the writer and recheck before ever serving stale legacy entries.
  if ! sudo -n systemctl stop blockcolc-cloud; then
    echo "Cannot fence the database writer; leaving the selected release unchanged." >&2
    return 1
  fi
  if ! rollback_compatible; then
    echo "Rollback blocked after stopping the writer; restarting the selected release." >&2
    sudo -n systemctl start blockcolc-cloud || echo "Selected release could not start; manual recovery required." >&2
    return 1
  fi
}
