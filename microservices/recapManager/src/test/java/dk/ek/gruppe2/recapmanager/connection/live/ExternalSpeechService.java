package dk.ek.gruppe2.recapmanager.connection.live;

/** Connection settings only. TTS is started and owned outside the RecapManager project. */
record ExternalSpeechService(String target, String exchange, String queue, boolean plaintext) {
    static ExternalSpeechService from(LiveSupport live) {
        return new ExternalSpeechService(live.required("LIVE_TEST_TTS_GRPC_TARGET"),
                live.required("LIVE_TEST_TTS_EXCHANGE"), live.required("LIVE_TEST_TTS_QUEUE"),
                Boolean.parseBoolean(live.value("LIVE_TEST_TTS_GRPC_PLAINTEXT", "false")));
    }
}
