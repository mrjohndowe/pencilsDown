"""Run the same Gradle command again only after a temporary repository HTTP error."""

import re
import subprocess
import sys
import time

MAX_ATTEMPTS = 4
INITIAL_DELAY = 30
# Gradle emits this exact wording for HTTP responses from dependency repositories.
TRANSIENT_HTTP_ERROR = re.compile(r"Received status code (429|500|502|503|504)\b")


def run_attempt(command):
    """Stream Gradle output to the Actions log while detecting transient failures."""
    transient = False
    with subprocess.Popen(
        command,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        bufsize=1,
    ) as process:
        for line in process.stdout:
            print(line, end="", flush=True)
            if TRANSIENT_HTTP_ERROR.search(line):
                transient = True
        return process.wait(), transient


def run_with_retry(command, *, sleep=time.sleep):
    delay = INITIAL_DELAY
    for attempt in range(1, MAX_ATTEMPTS + 1):
        print(f"Gradle build attempt {attempt}/{MAX_ATTEMPTS}", flush=True)
        status, transient = run_attempt(command)
        if status == 0:
            return 0
        if not transient or attempt == MAX_ATTEMPTS:
            return status
        print(
            f"::warning::Gradle dependency server is throttled or temporarily "
            f"unavailable. Retrying in {delay}s (attempt {attempt + 1}/{MAX_ATTEMPTS}).",
            flush=True,
        )
        sleep(delay)
        delay *= 2


if __name__ == "__main__":
    sys.exit(run_with_retry(["bash", "gradlew", *sys.argv[1:]]))
