import os
from contextlib import asynccontextmanager
from pathlib import Path

import jwt
from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse
from graphql import GraphQLError, build_schema, graphql_sync
from pydantic import BaseModel

import history

issuer = os.environ["KEYCLOAK_ISSUER"]
audience = os.environ.get("KEYCLOAK_AUDIENCE", "storypathmanager")
keys = jwt.PyJWKClient(issuer.rstrip("/") + "/protocol/openid-connect/certs")
schema = build_schema(Path(__file__).with_name("schema.graphql").read_text())
schema.type_map["SceneVersion"].serialize = int


def identity(request: Request):
    scheme, _, token = request.headers.get("authorization", "").partition(" ")
    try:
        if scheme.lower() != "bearer" or not token:
            raise jwt.InvalidTokenError()
        key = keys.get_signing_key_from_jwt(token)
        claims = jwt.decode(token, key.key, algorithms=["RS256"], issuer=issuer, audience=audience,
                            options={"require": ["exp", "sub", "iss", "aud"]})
        if claims.get("typ") != "Bearer" or not claims["sub"]:
            raise jwt.InvalidTokenError()
        return claims["iss"], claims["sub"]
    except jwt.PyJWKClientConnectionError:
        raise HTTPException(503, "Identity provider unavailable") from None
    except jwt.PyJWTError:
        raise HTTPException(401, "Valid Keycloak access token required",
                            headers={"WWW-Authenticate": "Bearer"}) from None


def my_path(_root, info, limit=50, offset=0):
    if limit is None or offset is None or not 1 <= limit <= 100 or offset < 0:
        raise GraphQLError("Use limit 1–100 and offset >= 0")
    return history.choices(*info.context, limit, offset)


schema.query_type.fields["myStoryPath"].resolve = my_path


@asynccontextmanager
async def lifespan(_app):
    history.initialize()
    yield


app = FastAPI(title="StoryPathManager", lifespan=lifespan)


class Operation(BaseModel):
    query: str
    variables: dict | None = None
    operationName: str | None = None


@app.post("/graphql")
def graphql(operation: Operation, player=Depends(identity)):
    result = graphql_sync(schema, operation.query, context_value=player,
                          variable_values=operation.variables, operation_name=operation.operationName)
    return JSONResponse(result.formatted)
