# Nightly Postgres backups to Cloudflare R2 (#21). The same major version as the db service,
# so pg_dump and pg_restore always match the server. rclone comes from its official image
# (a static binary), so nothing is installed from a package mirror.
FROM rclone/rclone:1 AS rclone

FROM postgres:17-alpine
COPY --from=rclone /usr/local/bin/rclone /usr/local/bin/rclone
COPY backup.sh restore.sh /usr/local/bin/
ENTRYPOINT ["/usr/local/bin/backup.sh"]
CMD ["schedule"]
