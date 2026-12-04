package dk.ek.gruppe2.recapmanager.connection.live;

/** Connection settings only. TTS is started and owned outside the RecapManager project. */
record ExternalSpeechService(String url, String exchange, String queue) {
    static ExternalSpeechService from(LiveSupport live) {
        return new ExternalSpeechService(live.required("LIVE_TEST_TTS_GRAPHQL_URL"),
                live.required("LIVE_TEST_TTS_EXCHANGE"), live.required("LIVE_TEST_TTS_QUEUE"));
    }
}
