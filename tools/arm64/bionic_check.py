"""Runs ALO's yt-dlp bridge with the Python packages of the arm64 APK on Android's libc.

Started by run-bionic-check.sh inside a Termux container on an arm64 machine, with
Chaquopy's Python 3.15 for arm64-v8a and the packages unpacked from the APK. Checks that
curl_cffi imports, that yt-dlp lists its browser targets as available, and that a download
a fake Cloudflare check blocks succeeds when retried with the options ALO adds
(core Impersonation.retryArgs). With ALO_HTTPS_URL set, it also downloads that file over
HTTPS posing as a browser.
"""

import http.server
import os
import platform
import sys
import tempfile
import threading

import alo_ytdlp

CLIP = open(os.environ["ALO_CLIP"], "rb").read()


class FakeCloudflare(http.server.BaseHTTPRequestHandler):
    """Answers like a Cloudflare challenge unless the request carries browser client hints."""

    def do_GET(self):
        if "sec-ch-ua" not in {key.lower() for key in self.headers.keys()}:
            body = b"<html><head><title>Just a moment...</title></head></html>"
            self.send_response(403)
            self.send_header("cf-mitigated", "challenge")
            self.send_header("Content-Type", "text/html")
        else:
            body = CLIP
            self.send_response(200)
            self.send_header("Content-Type", "video/mp4")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def download(url, extra):
    out_dir = tempfile.mkdtemp()
    code, _, err, _ = alo_ytdlp.run(
        "dl", ["--ignore-config", "--no-cache-dir", "-P", out_dir, *extra, url], None, False, None)
    return code, err, os.listdir(out_dir)


def main():
    print("Python %s on %s %s (%s)" % (platform.python_version(), sys.platform, platform.machine(), sys.executable))
    assert sys.platform == "android" and platform.machine() == "aarch64", "not Android arm64"
    print("yt-dlp", alo_ytdlp.version(None))

    curl = alo_ytdlp.curl_cffi_version()
    assert curl, "curl_cffi does not import"
    import curl_cffi
    import _cffi_backend
    print("curl_cffi %s from %s" % (curl, curl_cffi.__file__))
    print("cffi backend from", _cffi_backend.__file__)

    code, out, err, _ = alo_ytdlp.run("list", ["--ignore-config", "--list-impersonate-targets"], None, True, None)
    print(out)
    chrome = [line for line in out.splitlines()
              if line.lower().startswith("chrome") and line.rstrip().endswith("curl_cffi")]
    assert code == 0 and chrome, "no available Chrome target: exit %d\n%s" % (code, err)

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), FakeCloudflare)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = "http://127.0.0.1:%d/alo-test-clip.mp4" % server.server_address[1]

    code, err, files = download(url, [])
    print("plain attempt: exit %d, files %s\n%s" % (code, files, err.strip()))
    assert code != 0 and "Cloudflare anti-bot challenge" in err, "the fake challenge did not block yt-dlp"

    code, err, files = download(url, ["--impersonate", "chrome", "--extractor-args", "generic:impersonate"])
    print("as a browser: exit %d, files %s\n%s" % (code, files, err.strip()))
    assert code == 0 and files, "the download posing as a browser failed"
    server.shutdown()

    # HTTPS through curl_cffi: its TLS stack and certifi's CA bundle on Android's libc.
    https_url = os.environ.get("ALO_HTTPS_URL")
    if https_url:
        code, err, files = download(https_url, ["--impersonate", "chrome"])
        print("HTTPS as a browser: exit %d, files %s\n%s" % (code, files, err.strip()))
        assert code == 0 and files, "the HTTPS download posing as a browser failed"
    print("OK: browser impersonation works with the arm64 APK's packages")


if __name__ == "__main__":
    main()
