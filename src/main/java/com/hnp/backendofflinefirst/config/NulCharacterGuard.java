package com.hnp.backendofflinefirst.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * Keeps U+0000 out of the application (R-59). PostgreSQL stores it in neither text nor jsonb, so one
 * invisible character, read from a damaged label or pasted from another program, failed the statement
 * that stored it: a whole round or filing was answered with an error on every delivery, and nothing on
 * the tablet said which answer to correct.
 *
 * <p>In a JSON body it is dropped, because the rest of that answer is work somebody did. In a panel
 * form or an address it is refused with 400: no browser field produces one.
 */
@Configuration
public class NulCharacterGuard {

    @Bean
    public JsonMapperBuilderCustomizer nulCharactersAreDropped() {
        SimpleModule module = new SimpleModule("nul-characters");
        module.addDeserializer(String.class, new WithoutNul());
        return builder -> builder.addModule(module);
    }

    @Bean
    public HttpFirewall httpFirewall() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.setAllowedParameterValues(value -> value.indexOf('\0') < 0);
        return firewall;
    }

    private static final class WithoutNul extends StdScalarDeserializer<String> {

        private WithoutNul() {
            super(String.class);
        }

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            String value = StringDeserializer.instance.deserialize(parser, context);
            return value == null || value.indexOf('\0') < 0 ? value : value.replace("\0", "");
        }
    }
}
