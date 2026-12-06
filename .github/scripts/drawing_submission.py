import argparse
import json
import re
import shutil
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener


SUBMISSIONS = Path("docs/submissions")
GALLERY = Path("docs/drawings.json")
GITHUB_MEDIA = {
    "github-production-user-asset-6210df.s3.amazonaws.com",
    "objects.githubusercontent.com",
    "private-user-images.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "user-images.githubusercontent.com",
}
ATTACHMENT_PATH = re.compile(
    r"/(?:user-attachments/(?:assets|files)/|[^/]+/[^/]+/(?:assets|files)/)"
)
URL = re.compile(r"""https://[^\s<>\]()`"']+""")
MAX_BYTES = 100_000_000


def https_url(url):
    parsed = urlsplit(url)
    return (
        parsed.scheme == "https" and parsed.hostname and parsed.port in (None, 443)
        and parsed.username is None and parsed.password is None
    )


def attachment_url(url):
    if not https_url(url):
        return False
    parsed = urlsplit(url)
    return (
        parsed.hostname in GITHUB_MEDIA
        or parsed.hostname == "github.com" and ATTACHMENT_PATH.match(parsed.path) is not None
    )


class AttachmentRedirect(HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, msg, headers, newurl):
        if not attachment_url(newurl):
            raise ValueError("The attachment redirected outside GitHub's media service.")
        return super().redirect_request(request, fp, code, msg, headers, newurl)


def media_type(header):
    if header.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image", "png"
    if header.startswith(b"\xff\xd8\xff"):
        return "image", "jpg"
    if header.startswith((b"GIF87a", b"GIF89a")):
        return "image", "gif"
    if header.startswith(b"RIFF") and header[8:12] == b"WEBP":
        return "image", "webp"
    if header[4:8] == b"ftyp":
        return "video", "mov" if header[8:12] == b"qt  " else "mp4"
    if header.startswith(b"\x1a\x45\xdf\xa3") and b"webm" in header:
        return "video", "webm"
    raise ValueError("An attachment is not a supported image or video.")


def download(url, directory, number, index):
    opener = build_opener(AttachmentRedirect)
    request = Request(url, headers={"User-Agent": "pencilsDown-gallery-import"})
    with opener.open(request, timeout=25) as source:
        size = source.headers.get("Content-Length")
        if size is not None and int(size) > MAX_BYTES:
            raise ValueError("An attachment exceeds the 100 MB limit.")
        header = source.read(512)
        kind, extension = media_type(header)
        filename = f"media-{index}.{extension}"
        with (directory / filename).open("wb") as output:
            output.write(header)
            total = len(header)
            while chunk := source.read(64 * 1024):
                total += len(chunk)
                if total > MAX_BYTES:
                    raise ValueError("An attachment exceeds the 100 MB limit.")
                output.write(chunk)
        if size is not None and total != int(size):
            raise ValueError("An attachment download was incomplete.")
    return {"kind": kind, "path": f"submissions/issue-{number}/{filename}"}


def issue_fields(issue, number):
    if (
        issue.get("number") != number or issue.get("state") != "open"
        or "pull_request" in issue or not issue.get("body")
    ):
        raise ValueError("Enter the number of an open drawing submission issue.")
    fields = {}
    parts = re.split(r"^### ([^\n]+)\n", issue["body"].replace("\r\n", "\n"), flags=re.M)
    for label, value in zip(parts[1::2], parts[2::2]):
        if label in fields:
            raise ValueError("The issue has duplicate submission fields.")
        value = value.strip()
        fields[label] = "" if value == "_No response_" else value
    return fields


def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def import_issue(issue_path, number):
    fields = issue_fields(json.loads(issue_path.read_text(encoding="utf-8")), number)
    title = fields.get("Drawing title")
    artist = fields.get("Artist name or handle")
    source = fields.get("Source")
    nsfw = fields.get("NSFW")
    permission = fields.get("Publication permission", "")
    if not title or not artist or source not in ("pencilsDown", "PENUP") or nsfw not in ("Yes", "No"):
        raise ValueError("The issue lacks required drawing submission fields.")
    if not re.search(r"^- \[[xX]\] Any attached artwork is mine or I have the artist's permission", permission, re.M):
        raise ValueError("The submission must confirm publication permission.")
    original = fields.get("Public artwork link", "")
    if original and (not URL.fullmatch(original) or not https_url(original)):
        raise ValueError("The original artwork link must be a single HTTPS URL.")
    uploads = fields.get("Artwork files") or fields.get("Artwork file", "")
    urls = list(dict.fromkeys(URL.findall(uploads)))
    if uploads and (not urls or any(not attachment_url(url) for url in urls)):
        raise ValueError("Upload artwork using the issue form's GitHub attachment field.")
    if not urls and not original:
        raise ValueError("The issue needs an artwork attachment or original link.")

    entry = {"title": title, "artist": artist, "source": source, "nsfw": nsfw == "Yes"}
    if caption := fields.get("Caption and image description"):
        entry["caption"] = caption
    if original:
        entry["url"] = original

    SUBMISSIONS.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=SUBMISSIONS) as scratch:
        directory = Path(scratch) / "drawing"
        directory.mkdir()
        if urls:
            entry["media"] = [
                download(url, directory, number, index) for index, url in enumerate(urls, 1)
            ]
        write_json(directory / "drawing.json", entry)
        destination = SUBMISSIONS / f"issue-{number}"
        if destination.exists():
            raise ValueError("This issue already has a gallery entry.")
        shutil.move(directory, destination)


def add_video_covers(entry):
    media = entry.get("media", [])
    if any(attachment["kind"] == "image" for attachment in media):
        return
    for attachment in media:
        relative_video = Path(attachment["path"])
        relative_cover = relative_video.with_name(f"{relative_video.stem}-poster.jpg")
        cover = GALLERY.parent / relative_cover
        try:
            result = subprocess.run(
                [
                    "ffmpeg", "-v", "error", "-nostdin", "-y",
                    "-protocol_whitelist", "file", "-sseof", "-1",
                    "-i", str(GALLERY.parent / relative_video),
                    "-map", "0:V:0", "-vf", r"scale=min(720\,iw):-1,reverse",
                    "-frames:v", "1", "-q:v", "3", "-update", "1", str(cover),
                ],
                capture_output=True,
                timeout=30,
            )
            if result.returncode == 0 and cover.is_file():
                attachment["poster"] = relative_cover.as_posix()
                continue
        except (OSError, subprocess.TimeoutExpired):
            pass
        cover.unlink(missing_ok=True)
        print(f"::warning::Could not create a video cover for {relative_video.name}.")


def build_gallery():
    paths = sorted(
        SUBMISSIONS.glob("issue-*/drawing.json"), key=lambda path: int(path.parent.name[6:]), reverse=True
    )
    entries = [json.loads(path.read_text(encoding="utf-8")) for path in paths]
    if entries:
        for entry in entries:
            add_video_covers(entry)
        existing = json.loads(GALLERY.read_text(encoding="utf-8"))
        write_json(GALLERY, entries + existing)


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    submit = commands.add_parser("import")
    submit.add_argument("issue_path", type=Path)
    submit.add_argument("number", type=int)
    commands.add_parser("build")
    args = parser.parse_args()
    try:
        if args.command == "import":
            import_issue(args.issue_path, args.number)
        else:
            build_gallery()
    except (OSError, ValueError) as error:
        # Network errors can carry signed attachment URLs. Show only the error type.
        message = type(error).__name__ if isinstance(error, OSError) else str(error)
        parser.exit(1, f"Gallery: {message}\n")


if __name__ == "__main__":
    main()
