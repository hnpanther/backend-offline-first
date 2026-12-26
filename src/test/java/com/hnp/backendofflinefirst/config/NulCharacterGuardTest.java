package com.hnp.backendofflinefirst.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.firewall.RequestRejectedException;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("R-59: PostgreSQL stores no NUL, so none gets past the edge")
class NulCharacterGuardTest {

    private final NulCharacterGuard guard = new NulCharacterGuard();

    @Test
    void aJsonBodyLosesOnlyTheCharacter() {
        JsonMapper.Builder builder = JsonMapper.builder();
        guard.nulCharactersAreDropped().customize(builder);

        Map<?, ?> read = builder.build().readValue("""
                {"text":"a\\u0000b","rows":[{"cell":"\\u0000۱۲"}],"number":4.5,"none":null,"line":"x\\ny"}
                """, Map.class);

        assertThat(read.get("text")).isEqualTo("ab");
        assertThat(read.get("rows")).isEqualTo(List.of(Map.of("cell", "۱۲")));
        assertThat(read.get("number")).isEqualTo(4.5);
        assertThat(read.get("none")).isNull();
        assertThat(read.get("line")).isEqualTo("x\ny");
    }

    @Test
    void aPanelFormThatCarriesOneIsRefusedAndAnyOtherTextIsRead() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/log-sheets/1/draft");
        request.setServletPath("/log-sheets/1/draft");
        request.setParameter("bad", "a\0b");
        request.setParameter("good", "سطر یک\nسطر دو\t%<");

        var wrapped = guard.httpFirewall().getFirewalledRequest(request);

        assertThat(wrapped.getParameter("good")).isEqualTo("سطر یک\nسطر دو\t%<");
        assertThatThrownBy(() -> wrapped.getParameter("bad")).isInstanceOf(RequestRejectedException.class);
    }
}
