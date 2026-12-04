"""Prepare disposable settings for the recap-tts-connections GitHub Actions job.

The workflow calls this script with `prepare` before starting its dependencies.
It is not part of TTS startup, local Compose startup or deployment configuration.
Ollama and ElevenLabs are mocked by the test runners; this script never supplies
real provider credentials or performs login/Keycloak setup.
"""
import os
import secrets
import sys

def export(name, value, secret=False):
    # GitHub's masking command hides the value in subsequent workflow log output.
    if secret:
        print(f"::add-mask::{value}")
    # GITHUB_ENV is a runner-provided file. Values appended here become environment
    # variables in later steps of this job, including Compose and the test runners.
    with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as output:
        output.write(f"{name}={value}\n")

def prepare():
    # Generate fresh credentials per invocation rather than use deployment secrets.
    # Compose dependencies and their test clients receive these same values so
    # database, broker, storage and internal authentication settings agree.
    credentials = {name: secrets.token_hex(24) for name in (
        "MYSQL_ROOT_PASSWORD", "TTS_MYSQL_PASSWORD", "TTS_MYSQL_ROOT_PASSWORD",
        "RABBITMQ_PASSWORD", "TTS_LOCAL_MINIO_PASSWORD", "INTERNAL_GATEWAY_SECRET", "TTS_EVENT_SECRET")}
    for name,value in credentials.items():
        export(name,value,secret=True)
    # Tests run on the runner host, so clients use localhost and published Compose
    # ports. Containers use the service addresses defined in their Compose files.
    # The account/character IDs below are test inputs, not real account provisioning.
    settings = {
        "TTS_MYSQL_USERNAME": "ci_tts", "RABBITMQ_USERNAME": "ci_rabbit",
        "RABBITMQ_HOST": "localhost", "RABBITMQ_PORT": "5672",
        "MINIO_ENDPOINT": "http://localhost:9002", "MINIO_PUBLIC_ENDPOINT": "http://localhost:9002",
        "MINIO_ACCESS_KEY": "local_minio", "MINIO_SECRET_KEY": credentials["TTS_LOCAL_MINIO_PASSWORD"],
        "MINIO_BUCKET": "tts-ci-audio", "MINIO_REGION": "us-east-1",
        "LIVE_TEST_TTS_MYSQL_URI": "jdbc:mysql://localhost:3313/tts_metadata?connectionTimeZone=UTC",
        "LIVE_TEST_TTS_MYSQL_USERNAME": "ci_tts", "LIVE_TEST_TTS_MYSQL_PASSWORD": credentials["TTS_MYSQL_PASSWORD"],
        "LIVE_TEST_ACCOUNT_ID": "42", "LIVE_TEST_CHARACTER_ID": "1", "LIVE_TEST_TIMEOUT_SECONDS": "120",
    }
    # Some client settings repeat a generated credential under another variable
    # name (for example MINIO_SECRET_KEY); mask those aliases as well.
    for name,value in settings.items():
        export(name,value,secret="PASSWORD" in name or "SECRET" in name)

if __name__ == "__main__":
    # Usage in GitHub Actions: python3 tools/ci/connection_environment.py prepare
    {"prepare": prepare}[sys.argv[1]]()
