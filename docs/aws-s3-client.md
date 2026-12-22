# The AWS CLI against an S3-compatible store on the plant network

How to use `aws s3` with a store that is not Amazon: which address to give it, and in particular how
to make it call **`https://files.example.ir/s3/<bucket>/<key>`** instead of
`https://s3.example.ir/…` or `https://<bucket>.s3.example.ir/…`. Nothing here leaves the plant
network. Replace `files.example.ir`, `erp` and the keys with your own.

Two kinds of store are meant, and they differ in one point ([which address](#which-address)):

* **file-management's `/s3`** — an application that serves S3 itself, under the path `/s3`;
* **SeaweedFS, MinIO, Ceph RGW** — a store that serves S3 at the root of its own host or port.

This backend is configured separately, with `APP_STORAGE_S3_*`
([deployment.md](deployment.md#attachments-in-an-s3-bucket)); the CLI is for looking into the bucket,
copying files in or out, and backups.

## The short answer

```bash
aws configure set region us-east-1 --profile plant
aws configure set endpoint_url https://files.example.ir/s3 --profile plant
aws configure set s3.addressing_style path --profile plant
aws configure --profile plant          # asks for the access key id and the secret; Enter keeps the rest

aws s3 ls --profile plant              # the buckets
aws s3 ls s3://erp/ --profile plant    # one bucket
```

Without a saved profile, name the address on every command:

```bash
aws --endpoint-url https://files.example.ir/s3 s3 ls s3://erp/
```

`s3://erp/…` stays as it is. It is the CLI's own notation for *bucket* and *key*, not an address; the
address comes only from the endpoint.

## Why the bucket sometimes becomes part of the host name

S3 has two ways to write the same object:

| Style | Address of `s3://erp/a/b.pdf` with the endpoint `https://files.example.ir/s3` |
|---|---|
| **path** | `https://files.example.ir/s3/erp/a/b.pdf` |
| virtual (virtual-hosted) | `https://erp.files.example.ir/s3/a/b.pdf` |

The virtual style needs a DNS name and a certificate for every bucket, which a plant server does not
have. The symptom is `Could not connect to the endpoint URL: "https://erp.files.example.ir/…"`.

| What is set | What is called |
|---|---|
| no endpoint | Amazon: `https://erp.s3.amazonaws.com/…` — never right here |
| an endpoint, `addressing_style` absent or `auto` | path style |
| an endpoint, `addressing_style = path` | path style, whatever a later version decides `auto` means — **set this** |
| an endpoint, `addressing_style = virtual` | the bucket in the host name; remove the setting |

There is no command-line option for the style. It is a setting of the profile:

```bash
aws configure get s3.addressing_style --profile plant     # what is set now
aws configure set s3.addressing_style path --profile plant
```

## Which address

| Store | Endpoint |
|---|---|
| file-management | `https://files.example.ir/s3` — the application's own address and `/s3` |
| SeaweedFS, MinIO, Ceph RGW | its own host or port and **no path**: `https://s3.example.ir` or `http://10.0.0.5:8333` |

**Do not put a store of the second kind under a path** (`https://files.example.ir/s3/` proxied to
SeaweedFS). Every S3 request is signed over the path the client sent. A proxy that removes `/s3`
changes what was signed and the store answers `403 SignatureDoesNotMatch`. SeaweedFS can be told the
removed prefix (`X-Forwarded-Prefix`), but then only plain ASCII keys worked in our test; keys with
Persian letters, a space or `+` were still refused. Give such a store a name or a port of its own.

## Saving it once

`~/.aws/config` (Windows: `%UserProfile%\.aws\config`):

```ini
[profile plant]
region = us-east-1
endpoint_url = https://files.example.ir/s3
request_checksum_calculation = when_required
response_checksum_validation = when_required
s3 =
  addressing_style = path
```

`~/.aws/credentials`, readable by this user only (`chmod 600`):

```ini
[plant]
aws_access_key_id = FM…
aws_secret_access_key = …
```

* The two spaces before `addressing_style` matter: it belongs to `s3 =`.
* `region` must be there, although it names no real place. file-management answers `us-east-1`.
* `endpoint_url` in a profile needs AWS CLI **2.13 or later** (`aws --version`). An older one needs
  `--endpoint-url` on every command.
* The two `checksum` lines turn off the additional checksums that newer versions send with every
  upload. Current SeaweedFS and file-management accept them; an older store may refuse the upload.
* `export AWS_PROFILE=plant` (PowerShell: `$env:AWS_PROFILE = 'plant'`) saves typing `--profile`.

The same with environment variables, for a script or a container:

```bash
export AWS_ENDPOINT_URL_S3=https://files.example.ir/s3
export AWS_DEFAULT_REGION=us-east-1
export AWS_ACCESS_KEY_ID=…  AWS_SECRET_ACCESS_KEY=…
```

There is no variable for the addressing style; `auto` is right here. The order is: `--endpoint-url`,
then `AWS_ENDPOINT_URL_S3`, then `AWS_ENDPOINT_URL`, then the profile. `AWS_IGNORE_CONFIGURED_ENDPOINT_URLS=true`
switches the last three off. Do not write a secret on a command line: it stays in the shell's history.

**The key for file-management** is made on its API key page with «سازگار با S3» as the kind. Its secret
is shown once. A bucket there is a top-level folder, written in lower case with `-` for `_`. An
`fmk_…` key is for another API and is refused.

## A certificate of the plant's own CA

`SSL: CERTIFICATE_VERIFY_FAILED` means that the CLI does not know the plant's CA. It does not read the
Windows certificate store. Give it the CA file (PEM):

```bash
aws configure set ca_bundle /etc/ssl/certs/plant-ca.pem --profile plant
```

or `AWS_CA_BUNDLE`, or `--ca-bundle`. Do not use `--no-verify-ssl`: it accepts any server.

## Everyday commands

Each with `--profile plant`, or after setting `AWS_PROFILE`.

```bash
aws s3 ls s3://erp/P-1234/                                   # one folder; the final / matters
aws s3 ls s3://erp/P-1234/ --recursive --human-readable --summarize

aws s3 cp contract.pdf s3://erp/P-1234/contract.pdf          # upload
aws s3 cp s3://erp/P-1234/contract.pdf .                     # download
aws s3 cp ./reports s3://erp/reports/ --recursive

aws s3 sync ./reports s3://erp/reports/ --dryrun             # look first
aws s3 sync ./reports s3://erp/reports/

aws s3 rm s3://erp/P-1234/contract.pdf --dryrun
aws s3 presign s3://erp/P-1234/contract.pdf --expires-in 3600   # a link for one hour, no key needed

aws s3api head-object --bucket erp --key P-1234/contract.pdf    # size, type, version
aws s3api get-object  --bucket erp --key P-1234/contract.pdf --range bytes=0-1023 first-kb.bin
```

* `sync --delete` and `rm --recursive` remove files. Run them with `--dryrun` first. On
  file-management, `rm` removes **every version** of the file.
* A pre-signed link is valid for at most 7 days and opens for whoever holds it.
* A large file goes up in parts by itself. Nothing has to be set.
* On file-management, `aws s3 mb` / `rb` (a bucket), `mv` and a copy from one key to another are not
  available: they answer `501 NotImplemented`. Create folders in its pages; download and upload instead
  of moving.
* **Never delete or rename objects in this backend's bucket** (`attachments/`, `reference-documents/`,
  `imports/`): the database names them.

## The nginx in front of a server that serves `/s3`

The address must reach the application exactly as it was sent:

```nginx
location /s3 {                              # no trailing /, or a call to /s3 becomes a redirect
    proxy_pass http://127.0.0.1:8080;       # no path and no trailing / here: the address stays unchanged
    proxy_set_header Host $http_host;       # $host drops the port, and the signature covers it
    client_max_body_size 1100m;
    proxy_request_buffering off;
    proxy_http_version 1.1;
    proxy_read_timeout 600s;
}
```

`proxy_pass http://127.0.0.1:8080/;` — one `/` more — is the usual mistake: nginx then removes the
prefix, and also rewrites the encoding of Persian names, both of which break the signature.

## When it does not work

`--debug` prints the address that was really called: look for `Making request` and `url`.

```bash
aws s3 ls s3://erp/ --profile plant --debug 2>&1 | grep -iE "making request|endpoint"
```

| Message | Cause |
|---|---|
| `Could not connect to the endpoint URL: "https://erp.files…"` | the virtual style: set `s3.addressing_style path` |
| `Could not connect to the endpoint URL: "https://…amazonaws.com/…"`, or `InvalidAccessKeyId` from Amazon | no endpoint reached the command: the wrong profile, or a CLI older than 2.13 |
| `SignatureDoesNotMatch` on everything | a wrong secret; or the proxy removes `/s3` or sends `Host` without the port |
| `SignatureDoesNotMatch` only for Persian names, spaces or `+` | the proxy rewrites the path: a path or a `/` after `proxy_pass http://…:port` |
| `SignatureDoesNotMatch` only for `aws s3 ls` without a bucket | a store behind a prefix-removing proxy; see [which address](#which-address) |
| `RequestTimeTooSkewed` | this machine's clock is more than 15 minutes off |
| `InvalidAccessKeyId` | the key is unknown, disabled or expired; on file-management also a key of another kind |
| `NoSuchBucket` | the name, or on file-management a key without a grant on that folder |
| `AccessDenied` | the key may not do this; on file-management also creating folders and deleting files, each of which is a checkbox of the key |
| `413 Request Entity Too Large`, HTML in the answer | nginx's `client_max_body_size` |
| `NotImplemented` (501) | the store does not offer that operation |
| `You must specify a region` | `region` is missing |

## Without internet, on Windows

Bring the installer from a connected machine: `AWSCLIV2.msi` for Windows, `awscli-exe-linux-x86_64.zip`
for Linux. It needs nothing else and calls no Amazon address once an endpoint is set. In Git Bash an
argument starting with a single `/` is rewritten into a Windows path: use PowerShell for `s3api --key /…`.

## What this was checked with

On 2026-12-22, with botocore 1.45.5, the library the AWS CLI is built on; **the `aws` program itself was
not installed on that machine**, so its options are from its documentation. Checked: the addresses of
every style above; `plant`-style profiles and `AWS_ENDPOINT_URL_S3`; list, upload (single and in parts),
delete and pre-signed links through nginx 1.30 to SeaweedFS 4.48 on a host of its own, with and without
the additional checksums, and the failures named in the table under a stripped prefix, a `Host` without
the port and a small body limit. file-management's own signature code accepted requests signed for
`https://files.example.ir/s3`, with a Persian key, a space, a `+` and a port.
