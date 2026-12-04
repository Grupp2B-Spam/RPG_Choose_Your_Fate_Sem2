# Keycloak, with its configuration baked in.
#
# Why this exists rather than running quay.io/keycloak/keycloak directly:
# several of Keycloak's options are BUILD-time, not run-time --
# KC_HEALTH_ENABLED and KC_HTTP_RELATIVE_PATH among them. Setting them as
# environment variables on a stock image does work, but it makes the server
# re-run Quarkus augmentation on every boot, and the result is cached in the
# container's own writable layer, which a restart throws away.
#
# On an idle machine that costs about fifteen seconds and is easy to miss. On
# this one, with the rest of the cluster running, it took over twenty minutes
# and the kubelet killed the container mid-build -- which starts the next
# attempt from the beginning. It never converges.
#
# Building here moves that work to image build time, where it happens once.
FROM quay.io/keycloak/keycloak:26.8.2 AS build

# These three are the build-time options. They have to match what the
# Deployment expects, or the server rebuilds at boot and this file was pointless.
ENV KC_HEALTH_ENABLED=true
ENV KC_HTTP_RELATIVE_PATH=/auth
# The embedded file-backed database. Not a production choice and the manifest
# says so; it is what lets this run as one pod instead of two, and nothing
# about issuing or signing a token differs.
ENV KC_DB=dev-file

RUN /opt/keycloak/bin/kc.sh build

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=build /opt/keycloak/ /opt/keycloak/
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
