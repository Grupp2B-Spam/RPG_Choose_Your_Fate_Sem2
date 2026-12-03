import json
import os
import tempfile
import time
import unittest
from unittest.mock import Mock, patch
from uuid import uuid4

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

os.environ.setdefault("KEYCLOAK_ISSUER", "https://login.example/realms/story")
import api
import history
import worker


class StoryFlow(unittest.TestCase):
    def test_choice_delivery_and_private_query(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict(os.environ, {"HISTORY_DB": tmp + "/db"}), TestClient(api.app) as client:
            event = dict(eventType="player-choice.made", schemaVersion=1, eventId=str(uuid4()),
                         occurredAt="2026-11-17T13:42:01.284Z",
                         payload=dict(characterId="char-123", sceneId=42, sceneVersion=7, choiceId=118,
                                      choiceLabel="Trust him", beat="You chose to trust the innkeeper.",
                                      destinationSceneId=58))
            ch = Mock()
            for _ in range(2):
                worker.receive(ch, Mock(delivery_tag=1), None, json.dumps(event))
            self.assertEqual(ch.basic_ack.call_count, 2)
            event["payload"]["beat"] = "Conflict"
            worker.receive(ch, Mock(delivery_tag=2), None, json.dumps(event))
            ch.basic_reject.assert_called_once_with(2, requeue=False)
            history.bind("char-123", api.issuer, "alice")
            with self.assertRaises(ValueError):
                history.bind("char-123", api.issuer, "bob")

            query = {"query": "{ myStoryPath { choiceId sceneVersion } }"}
            self.assertEqual(client.post("/graphql", json=query).status_code, 401)
            private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
            def request(subject, aud=api.audience):
                claims = dict(sub=subject, iss=api.issuer, aud=aud, exp=int(time.time())+60, typ="Bearer")
                token = jwt.encode(claims, private, algorithm="RS256")
                return client.post("/graphql", json=query, headers={"Authorization": "Bearer " + token})
            with patch.object(api.keys, "get_signing_key_from_jwt", return_value=Mock(key=private.public_key())):
                self.assertEqual(request("alice").json()["data"]["myStoryPath"], [{"choiceId":"118","sceneVersion":7}])
                self.assertEqual(request("bob").json()["data"]["myStoryPath"], [])
                self.assertEqual(request("alice", "other-api").status_code, 401)
