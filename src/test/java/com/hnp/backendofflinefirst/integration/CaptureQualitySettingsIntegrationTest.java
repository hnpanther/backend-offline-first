package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.domain.CaptureQualityLevel;
import com.hnp.backendofflinefirst.service.AppSettingsService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Roadmap §87: the administrator's level for each kind of media reaches every tablet. */
@Transactional
class CaptureQualitySettingsIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired AppSettingsService settings;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/settings", "POST:/settings", "GET:/api/bootstrap"})
    void savedPerKindAndDelivered() throws Exception {
        bootstrap("STANDARD", "STANDARD", "STANDARD");

        save("photoQuality", "HIGH", "videoQuality", "LOW", "audioQuality", "STANDARD")
                .andExpect(flash().attributeExists("successMessage"));

        bootstrap("HIGH", "LOW", "STANDARD");
        assertThat(mvc.perform(get("/settings")).andReturn().getResponse().getContentAsString())
                .containsPattern("name=\"photoQuality\"[\\s\\S]*?value=\"HIGH\"\\s+selected=\"selected\"")
                .containsPattern("name=\"videoQuality\"[\\s\\S]*?value=\"LOW\"\\s+selected=\"selected\"");
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/settings", "POST:/settings", "GET:/api/bootstrap"})
    void aPageWithoutTheFieldsChangesNothingAndAnUnknownLevelIsRefusedWhole() throws Exception {
        save("photoQuality", "HIGH");
        save();
        assertThat(settings.getCaptureQuality().photo()).isEqualTo(CaptureQualityLevel.HIGH);

        save("photoQuality", "LOW", "audioQuality", "ULTRA").andExpect(flash().attributeExists("errorMessage"));
        assertThat(settings.getCaptureQuality().photo()).isEqualTo(CaptureQualityLevel.HIGH);
        assertThat(settings.getCaptureQuality().audio()).isEqualTo(CaptureQualityLevel.STANDARD);
    }

    private void bootstrap(String photo, String video, String audio) throws Exception {
        mvc.perform(get("/api/bootstrap")).andExpect(status().isOk())
                .andExpect(jsonPath("$.captureQuality.photo").value(photo))
                .andExpect(jsonPath("$.captureQuality.video").value(video))
                .andExpect(jsonPath("$.captureQuality.audio").value(audio));
    }

    private ResultActions save(String... extra) throws Exception {
        var request = post("/settings").with(csrf())
                .param("auditRetentionDays", "90").param("jwtExpiryMinutes", "480").param("excelExportMaxRows", "10000")
                .param("maxImagesPerField", "3").param("maxAudiosPerField", "1").param("maxVideosPerField", "1")
                .param("maxAudioSeconds", "120").param("maxVideoSeconds", "120");
        for (int i = 0; i < extra.length; i += 2) {
            request.param(extra[i], extra[i + 1]);
        }
        return mvc.perform(request).andExpect(status().is3xxRedirection());
    }
}
