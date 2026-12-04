#!/usr/bin/env python3
"""Show the same choice event in both demo subscriber queues (without removing it)."""
import base64
import json
import os
import urllib.request

RABBIT_USER = os.getenv("RABBITMQ_USERNAME") or os.getenv("RABBITMQ_USER", "rabbitmq")
RABBIT_PASSWORD = os.getenv("RABBITMQ_PASSWORD", "rabbitmq")
creds = base64.b64encode(f"{RABBIT_USER}:{RABBIT_PASSWORD}".encode()).decode("ascii")
for queue in ("storypathmanager.player-choice", "charactermanager.player-choice"):
    request = urllib.request.Request(
        f"http://localhost:15672/api/queues/%2F/{queue}/get",
        data=json.dumps({"count": 1, "ackmode": "ack_requeue_true", "encoding": "auto"}).encode(),
        method="POST",
        headers={"Authorization": f"Basic {creds}", "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=5) as response:
        messages = json.load(response)
    if messages:
        print(queue, json.dumps(json.loads(messages[0]["payload"]), indent=2))
    else:
        print(queue, "EMPTY: submit a choice first")
