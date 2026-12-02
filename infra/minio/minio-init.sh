#!/bin/sh
# Idempotent MinIO bootstrap: private versioned bucket + least-privilege app credentials.
# Note: the mc image is minimal (no sed/awk), so only POSIX sh builtins are used here.
set -eu

mc alias set local http://minio:9000 "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null

mc mb --ignore-existing "local/$MINIO_BUCKET"
mc version enable "local/$MINIO_BUCKET"
mc anonymous set none "local/$MINIO_BUCKET"

# Bucket-scoped policy: list + read + write objects. No DeleteObject (raw fingerprint ZIPs and
# issued payslip PDFs are evidence), no bucket deletion, no policy administration.
POLICY_FILE=/tmp/payroll-app-policy.json
cat > "$POLICY_FILE" <<EOF
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": ["s3:ListBucket", "s3:GetBucketLocation", "s3:ListBucketVersions"],
      "Resource": ["arn:aws:s3:::${MINIO_BUCKET}"]
    },
    {
      "Effect": "Allow",
      "Action": ["s3:GetObject", "s3:GetObjectVersion", "s3:PutObject"],
      "Resource": ["arn:aws:s3:::${MINIO_BUCKET}/*"]
    }
  ]
}
EOF
mc admin policy create local payroll-app "$POLICY_FILE" >/dev/null

if ! mc admin user info local "$MINIO_APP_ACCESS_KEY" >/dev/null 2>&1; then
  mc admin user add local "$MINIO_APP_ACCESS_KEY" "$MINIO_APP_SECRET_KEY" >/dev/null
fi
# Re-attaching an already attached policy is reported as an error; it is safe to ignore.
mc admin policy attach local payroll-app --user "$MINIO_APP_ACCESS_KEY" >/dev/null 2>&1 || true

echo "MinIO ready: bucket=$MINIO_BUCKET (private, versioned), app user=$MINIO_APP_ACCESS_KEY"
