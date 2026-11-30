package com.ledger.banking.config;

import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;

@Configuration
public class MoneyJsonConfig {
    /** JSON decimal strings keep all cents intact when parsed by a browser. */
    @Bean
    Jackson2ObjectMapperBuilderCustomizer exactMoney() {
        return builder -> builder.serializerByType(BigDecimal.class, ToStringSerializer.instance);
    }
}
