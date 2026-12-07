package dk.ek.gruppe2.storypath;

import graphql.GraphQLContext;
import graphql.execution.CoercedVariables;
import graphql.language.StringValue;
import graphql.language.Value;
import graphql.schema.Coercing;
import graphql.schema.CoercingParseLiteralException;
import graphql.schema.CoercingParseValueException;
import graphql.schema.CoercingSerializeException;
import graphql.schema.GraphQLScalarType;
import graphql.schema.idl.RuntimeWiring;
import java.util.Locale;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.stereotype.Component;

@Component
class SequenceScalar implements RuntimeWiringConfigurer {
    private static final String INVALID_SEQUENCE = "Expected a canonical nonnegative 64-bit decimal string";

    @Override
    public void configure(RuntimeWiring.Builder builder) {
        builder.scalar(GraphQLScalarType.newScalar().name("Long").coercing(new Coercing<Long, String>() {
            @Override
            public String serialize(Object value, GraphQLContext context, Locale locale) {
                if (value instanceof Long sequence && sequence >= 0) {
                    return sequence.toString();
                }
                throw new CoercingSerializeException(INVALID_SEQUENCE);
            }

            @Override
            public Long parseValue(Object value, GraphQLContext context, Locale locale) {
                try {
                    return parse(value);
                } catch (IllegalArgumentException invalid) {
                    throw new CoercingParseValueException(INVALID_SEQUENCE);
                }
            }

            @Override
            public Long parseLiteral(Value<?> value, CoercedVariables variables, GraphQLContext context, Locale locale) {
                try {
                    return parse(value instanceof StringValue literal ? literal.getValue() : null);
                } catch (IllegalArgumentException invalid) {
                    throw new CoercingParseLiteralException(INVALID_SEQUENCE);
                }
            }
        }).build());
    }

    private static long parse(Object value) {
        if (!(value instanceof String text) || !text.matches("0|[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException(INVALID_SEQUENCE);
        }
        return Long.parseLong(text);
    }
}
