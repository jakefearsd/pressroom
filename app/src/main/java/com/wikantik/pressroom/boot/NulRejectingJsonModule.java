package com.wikantik.pressroom.boot;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.BeanDescription;
import tools.jackson.databind.DeserializationConfig;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.deser.ValueDeserializerModifier;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.deser.std.DelegatingDeserializer;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.module.SimpleModule;

/**
 * Refuses U+0000 in any JSON string a request body carries. PostgreSQL cannot store it in a
 * text column, so it used to travel to the database as a parameter and come back as a
 * 500 from every text field of every write; refused here it is the API's 400 malformed body
 * for all of them at once (the JSP forms and query parameters guard their own input).
 */
public final class NulRejectingJsonModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    public NulRejectingJsonModule() {
        super("NulRejectingJsonModule");
        setDeserializerModifier(new Modifier());
    }

    /** Wraps the stock String deserializer. */
    private static final class Modifier extends ValueDeserializerModifier {

        private static final long serialVersionUID = 1L;

        @Override
        public ValueDeserializer<?> modifyDeserializer(DeserializationConfig config,
                BeanDescription.Supplier beanDesc, ValueDeserializer<?> deserializer) {
            return deserializer instanceof StringDeserializer ? new NulRejecting(deserializer) : deserializer;
        }
    }

    /** The stock String deserializer, whose result is refused when it holds a NUL. */
    private static final class NulRejecting extends DelegatingDeserializer {

        NulRejecting(ValueDeserializer<?> delegatee) {
            super(delegatee);
        }

        @Override
        protected ValueDeserializer<?> newDelegatingInstance(ValueDeserializer<?> newDelegatee) {
            return new NulRejecting(newDelegatee);
        }

        @Override
        public Object deserialize(JsonParser parser, DeserializationContext context) {
            Object value = super.deserialize(parser, context);
            if (value instanceof String text && text.indexOf('\0') >= 0) {
                throw MismatchedInputException.from(parser, String.class,
                        "A string holds U+0000, which cannot be stored.");
            }
            return value;
        }
    }
}
