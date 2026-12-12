package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.FieldDefinition;
import com.hnp.backendofflinefirst.entity.InstructionBlock;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.FieldDefinitionRepository;
import com.hnp.backendofflinefirst.repository.InstructionBlockRepository;
import com.hnp.backendofflinefirst.service.InstructionBlockService;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The read-only text editor places a text before a named field rather than at a bare number,
 * and previews the order the fill form shows (2026-12-12 review of V62–V63).
 */
class InstructionEditorPlacementIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired FieldDefinitionRepository fieldDefinitionRepository;
    @Autowired InstructionBlockRepository instructionBlockRepository;
    @Autowired InstructionBlockService instructionBlockService;

    MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/asset-classes/{classId}/fields", "POST:/asset-classes/{classId}/fields"})
    void theEditorOffersEachFieldAsAPlaceAndPreviewsTheMergedOrder() throws Exception {
        AssetClass assetClass = assetClass();
        field(assetClass, "temp", "دمای یاتاقان", 10);
        field(assetClass, "pressure", "فشار خروجی", 20);
        FieldDefinition gone = field(assetClass, "old", "حذف‌شده", 30);
        gone.setDeleted(true);
        fieldDefinitionRepository.saveAndFlush(gone);
        InstructionBlock note = instructionBlockService.addOwned(InstructionBlock.OWNER_CLASS, assetClass.getId(),
                "پیش از فشار شیر را ببندید", 15);

        String page = mockMvc.perform(get("/asset-classes/{id}/fields", assetClass.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("جای متن")))
                .andExpect(content().string(containsString("پیش از «دمای یاتاقان»")))
                .andExpect(content().string(containsString("پیش از «فشار خروجی»")))
                .andExpect(content().string(containsString("پس از همهٔ فیلدها")))
                .andExpect(content().string(containsString("ترتیب نمایش در فرم")))
                .andReturn().getResponse().getContentAsString();

        // A disabled field is not a place a text can be put.
        assertThat(page).doesNotContain("پیش از «حذف‌شده»");
        // The existing text at 15 shows before «فشار خروجی» (order 20), so that is preselected.
        String select = page.substring(page.indexOf("instructionOrder" + note.getId()));
        select = select.substring(0, select.indexOf("</select>"));
        assertThat(select).containsPattern("value=\"20\"\\s+selected");
        // The preview lists the text between the two fields.
        String preview = page.substring(page.indexOf("instruction-preview"));
        assertThat(preview.indexOf("دمای یاتاقان")).isLessThan(preview.indexOf("پیش از فشار شیر را ببندید"));
        assertThat(preview.indexOf("پیش از فشار شیر را ببندید")).isLessThan(preview.indexOf("فشار خروجی"));
    }

    @Test
    @WithAppUser(roles = "ADMIN", authorities = {"GET:/asset-classes/{classId}/fields", "POST:/asset-classes/{classId}/fields"})
    void choosingAFieldStoresItsOrderAndAfterAllStoresOnePastTheLast() throws Exception {
        AssetClass assetClass = assetClass();
        field(assetClass, "temp", "دما", 10);
        field(assetClass, "pressure", "فشار", 20);

        mockMvc.perform(post("/asset-classes/{id}/fields/instructions", assetClass.getId())
                        .param("body", "پیش از فشار").param("order", "20").with(csrf()))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/asset-classes/{id}/fields/instructions", assetClass.getId())
                        .param("body", "در پایان").param("order", "21").with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(instructionBlockService.active(InstructionBlock.OWNER_CLASS, assetClass.getId()))
                .extracting(InstructionBlock::getBody, InstructionBlock::getSortOrder)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("پیش از فشار", 20),
                        org.assertj.core.groups.Tuple.tuple("در پایان", 21));
        mockMvc.perform(get("/asset-classes/{id}/fields", assetClass.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(matchesPattern("(?s).*<option value=\"21\"[^>]*>پس از همهٔ فیلدها</option>.*")));
    }

    private AssetClass assetClass() {
        long now = System.currentTimeMillis();
        AssetClass assetClass = new AssetClass();
        assetClass.setName("Placement " + UUID.randomUUID());
        assetClass.setCreatedAt(now);
        assetClass.setUpdatedAt(now);
        return assetClassRepository.saveAndFlush(assetClass);
    }

    private FieldDefinition field(AssetClass assetClass, String key, String label, int order) {
        long now = System.currentTimeMillis();
        FieldDefinition field = new FieldDefinition();
        field.setClassId(assetClass.getId());
        field.setKey(key + "_" + System.nanoTime());
        field.setLabel(label);
        field.setDataType("number");
        field.setOrder(order);
        field.setVersion(1);
        field.setCreatedAt(now);
        field.setUpdatedAt(now);
        return fieldDefinitionRepository.saveAndFlush(field);
    }
}
