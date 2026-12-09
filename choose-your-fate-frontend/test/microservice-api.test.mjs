import assert from "node:assert/strict";
import test from "node:test";
import { apiGet } from "../src/api/authApi.ts";
import { loadCharacters, loadRaces, loadLoadout, createCharacter, loadScene, loadNextScenes, chooseOption, requestRecap } from "../src/api/gameApi.ts";
import { loadAccountProfile } from "../src/api/accountProfile.ts";

const json = (body, status = 200) => Response.json(body, { status });

test("character, inventory and scene requests use the session cookie contract without browser tokens", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url, options) => {
    calls.push({ url, options });
    return json(url === "/scenes/1?characterId=7" ? { id: "1", text: "A road.", choices: [] } : {});
  });
  await loadCharacters();
  await loadRaces();
  await loadLoadout(7);
  await loadScene(1, 7);
  await loadNextScenes(1);
  assert.deepEqual(calls.map(({ url }) => url), [
    "/choose-your-fate/characters/all/view", "/choose-your-fate/race-details",
    "/choose-your-fate/loadout/7", "/scenes/1?characterId=7", "/scenes/1/nextscenes",
  ]);
  for (const { options } of calls) {
    assert.equal(options.credentials, "same-origin");
    assert.equal(options.redirect, "error");
    assert.equal(options.headers["X-API-VERSION"], "1");
    assert.equal(options.headers["X-Requested-With"], "XMLHttpRequest");
    assert.equal(Object.keys(options.headers).some((key) => /authorization|account.*id|gateway.*secret|data-source/i.test(key)), false);
  }
});

test("character creation leaves ownership and starting location to the service", async (t) => {
  let sent;
  t.mock.method(globalThis, "fetch", async (url, options) => {
    sent = { url, options };
    return json({ id: 7 });
  });
  await createCharacter("Aria", 2);
  assert.equal(sent.url, "/choose-your-fate/characters");
  assert.equal(sent.options.method, "POST");
  assert.deepEqual(JSON.parse(sent.options.body), { name: "Aria", raceDetailsId: 2 });
});

test("choices are published to SceneManager with its string character ID and return the authoritative destination", async (t) => {
  let sent;
  t.mock.method(globalThis, "fetch", async (url, options) => {
    sent = { url, options };
    return json({ eventId: "accepted", nextSceneId: "village" }, 202);
  });
  const receipt = await chooseOption("cross roads", "left/door", 7);
  assert.equal(sent.url, "/scenes/cross%20roads/choices/left%2Fdoor");
  assert.equal(sent.options.method, "POST");
  assert.deepEqual(JSON.parse(sent.options.body), { characterId: "7" });
  assert.equal(receipt.nextSceneId, "village");
});

test("recap v2 exposes pending generation without fetching a monolith blob", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url, options) => {
    calls.push({ url, options });
    return json({ response: "A journey.", audioStatus: "PENDING", audioUrl: null, contentHash: "a".repeat(64) });
  });
  const recap = await requestRecap(7, true);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, "/choose-your-fate/ai/ask");
  assert.equal(calls[0].options.headers["X-API-VERSION"], "2");
  assert.deepEqual(JSON.parse(calls[0].options.body), { requestType: "PATH_SUMMARY", characterId: 7, audio: true });
  assert.equal(recap.audioStatus, "PENDING");
  assert.equal(recap.audioUrl, null);
});

test("READY narration keeps the signed download URL and makes no extra API request for audio bytes", async (t) => {
  const signedUrl = "http://localhost:9002/audio/speech/v1/hash.mp3?signature=test";
  const mock = t.mock.method(globalThis, "fetch", async () =>
    json({ response: "A journey.", audioStatus: "READY", audioUrl: signedUrl, contentHash: "a".repeat(64) }));
  const recap = await requestRecap(7, true);
  assert.equal(recap.audioUrl, signedUrl);
  assert.equal(recap.audioStatus, "READY");
  assert.equal(mock.mock.callCount(), 1);
});

test("the account uses the Keycloak email and session cookie without a separate display-name profile", async (t) => {
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url, options) => {
    calls.push({ url, options });
    return json({ email: "player@example.com", subject: "keycloak-player-id", profile: null });
  });
  const identity = await loadAccountProfile();
  assert.equal(identity.email, "player@example.com");
  assert.equal(identity.profile, null);
  assert.deepEqual(calls.map(({ url }) => url), ["/api/accounts/me"]);
  assert.ok(calls.every(({ options }) => options.credentials === "same-origin"));
});

test("session expiry, denied access and unavailable routing are reported instead of treated as data", async (t) => {
  for (const [status, message] of [[401, /session has ended/i], [403, /do not have access/i], [503, /not available/i]]) {
    const mock = t.mock.method(globalThis, "fetch", async () => json({}, status));
    await assert.rejects(loadCharacters(), message);
    mock.mock.restore();
  }
});

test("a SPA fallback or incomplete scene projection is not shown as valid gameplay", async (t) => {
  const mock = t.mock.method(globalThis, "fetch", async () => new Response("<html>app</html>", { headers: { "Content-Type": "text/html" } }));
  await assert.rejects(loadCharacters(), /unexpected response/i);
  mock.mock.restore();
  t.mock.method(globalThis, "fetch", async () => json({ id: "1", text: null, choices: [] }));
  await assert.rejects(loadScene(1, 7), /playable scene text/i);
});

test("API helpers reject external origins before sending the session request", async (t) => {
  const mock = t.mock.method(globalThis, "fetch", async () => { throw new Error("must not send"); });
  await assert.rejects(apiGet("//outside.example/path"), /same-origin/i);
  await assert.rejects(apiGet("https://outside.example/path"), /same-origin/i);
  assert.equal(mock.mock.callCount(), 0);
});
