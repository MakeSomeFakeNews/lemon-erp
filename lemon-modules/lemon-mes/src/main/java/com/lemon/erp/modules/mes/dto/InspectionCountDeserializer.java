package com.lemon.erp.modules.mes.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.exc.InvalidFormatException;

/** 定性缺陷数与允收件数按整件录入。禁止默认的浮点转整数截断，尤其不能把小于 1 的缺陷数当作 0。 */
public final class InspectionCountDeserializer extends ValueDeserializer<Integer> {

    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) {
        try {
            if (parser.currentToken().isNumeric()) {
                return parser.getDecimalValue().intValueExact();
            }
            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                return Integer.valueOf(parser.getString().trim());
            }
        } catch (ArithmeticException | NumberFormatException e) {
            throw InvalidFormatException.from(parser, "Expected a whole number", parser.getString(), Integer.class);
        }
        return context.reportInputMismatch(Integer.class, "Expected a whole number");
    }
}
