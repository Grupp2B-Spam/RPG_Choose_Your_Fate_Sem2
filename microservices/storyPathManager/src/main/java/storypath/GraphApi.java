package storypath;

import graphql.GraphqlErrorException;
import graphql.schema.Coercing;
import graphql.schema.GraphQLScalarType;
import java.math.BigInteger;
import java.sql.SQLException;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.graphql.data.method.annotation.*;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Controller;

@Controller
class GraphApi {
    private final History history;
    GraphApi(History history) { this.history = history; }

    @Bean static RuntimeWiringConfigurer scalar() {
        var version = GraphQLScalarType.newScalar().name("SceneVersion")
                .coercing(new Coercing<BigInteger,BigInteger>() {
                    @Override public BigInteger serialize(Object value, graphql.GraphQLContext context, java.util.Locale locale) { return (BigInteger) value; }
                }).build();
        return wiring -> wiring.scalar(version);
    }

    @QueryMapping List<Choice> myStoryPath(@Argument Integer limit, @Argument Integer offset,
                                          java.security.Principal principal) throws SQLException {
        if (limit == null || limit < 1 || limit > 100 || offset == null || offset < 0)
            throw GraphqlErrorException.newErrorException().errorClassification(ErrorType.BAD_REQUEST)
                    .message("Use limit 1–100 and offset >= 0").build();
        var jwt = ((JwtAuthenticationToken) principal).getToken();
        return history.choices(jwt.getClaimAsString("iss"), jwt.getSubject(), limit, offset);
    }
}
