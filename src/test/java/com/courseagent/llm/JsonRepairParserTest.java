package com.courseagent.llm;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class JsonRepairParserTest {

    private final JsonRepairParser parser = new JsonRepairParser(new ObjectMapper());

    @Test
    void parseObject_stripsMarkdownFenceAndProse() {
        String messy = "Sure! Here is the JSON:\n```json\n{\"route\":\"quiz\",\"quizType\":\"SHORT_ANSWER\",\"topic\":\"EOQ\"}\n```\nHope this helps.";
        JsonNode node = parser.parseObject(messy);
        assertEquals("quiz", node.path("route").asText());
        assertEquals("SHORT_ANSWER", node.path("quizType").asText());
        assertEquals("EOQ", node.path("topic").asText());
    }

    @Test
    void parseObject_rejectsEmptyOrInvalidJson() {
        assertThrows(IllegalArgumentException.class, () -> parser.parseObject(""));
        assertThrows(IllegalArgumentException.class, () -> parser.parseObject("Not a json string"));
        assertThrows(IllegalArgumentException.class, () -> parser.parseObject("{broken json"));
    }
}
