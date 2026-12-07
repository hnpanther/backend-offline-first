package com.hnp.backendofflinefirst.integration;

import com.hnp.backendofflinefirst.entity.AssetClass;
import com.hnp.backendofflinefirst.entity.AssetEntry;
import com.hnp.backendofflinefirst.entity.SubFunction;
import com.hnp.backendofflinefirst.repository.AssetClassRepository;
import com.hnp.backendofflinefirst.repository.AssetEntryRepository;
import com.hnp.backendofflinefirst.repository.SubFunctionRepository;
import com.hnp.backendofflinefirst.support.AbstractPostgresIntegrationTest;
import com.hnp.backendofflinefirst.support.WithAppUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Opening an asset for editing must not change the list behind the dialog.
 *
 * <p>The edit button used to be a link that named only {@code q} and {@code page}. The server
 * rendered the whole page again with the dialog open, and the class filter and page size were
 * gone, so the list visibly changed. After the save, {@code ListStateRedirectInterceptor}
 * restored the list from the {@code Referer} — the edit link's address, which had already lost
 * them. Now the link carries the whole list state, and {@code panel-edit-dialog.js} loads the form
 * alone from {@code GET /asset-entries/{id}/edit-form}.
 */
class AssetEditDialogIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired WebApplicationContext context;
    @Autowired AssetEntryRepository assetEntryRepository;
    @Autowired AssetClassRepository assetClassRepository;
    @Autowired SubFunctionRepository subFunctionRepository;

    MockMvc mockMvc;
    long stamp;
    AssetClass pumps;
    AssetEntry pump;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        stamp = System.nanoTime();
        pumps = assetClass("کلاس-ویرایش-" + stamp);
        pump = asset("EDIT-PUMP-" + stamp, "Edit pump", pumps);
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "POST:/asset-entries/{id}", "CAP:SCOPE_PLANT_WIDE"})
    void theEditFormIsServedAloneWithTheAssetsValues() throws Exception {
        String body = mockMvc.perform(get("/asset-entries/{id}/edit-form", pump.getId()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(body).contains("ویرایش دارایی", "name=\"assetCode\"", pump.getAssetCode(),
                "action=\"/asset-entries/" + pump.getId() + "\"", "name=\"_csrf\"");
        // Only the form: no layout, no list, no second copy of the page's scripts.
        assertThat(body).doesNotContain("<html", "enterprise-data-table", "<script");
    }

    /**
     * The panel answers a refusal with a redirect and a message, like every other page. The
     * script sees a redirected answer and follows the ordinary link instead of showing it.
     */
    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "CAP:SCOPE_PLANT_WIDE"})
    void whoMayNotSaveMayNotOpenTheForm() throws Exception {
        mockMvc.perform(get("/asset-entries/{id}/edit-form", pump.getId()))
                .andExpect(status().is3xxRedirection())
                .andExpect(content().string(not(containsString(pump.getAssetCode()))));
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "POST:/asset-entries/{id}", "CAP:SCOPE_PLANT_WIDE"})
    void anUnknownAssetIsRefusedTheSameWay() throws Exception {
        mockMvc.perform(get("/asset-entries/{id}/edit-form", Long.MAX_VALUE))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "POST:/asset-entries/{id}", "CAP:SCOPE_PLANT_WIDE"})
    void theEditLinkCarriesTheClassFilterAndThePageSize() throws Exception {
        mockMvc.perform(get("/asset-entries")
                        .param("q", "EDIT-PUMP-" + stamp)
                        .param("classId", String.valueOf(pumps.getId()))
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(
                        "/asset-entries?editId=" + pump.getId() + "&amp;q=EDIT-PUMP-" + stamp)))
                .andExpect(content().string(containsString("&amp;classId=" + pumps.getId())))
                .andExpect(content().string(containsString("&amp;size=100")))
                .andExpect(content().string(containsString(
                        "data-edit-fragment-url=\"/asset-entries/" + pump.getId() + "/edit-form\"")));
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "POST:/asset-entries/{id}", "CAP:SCOPE_PLANT_WIDE"})
    void theDialogOpenedByAddressStillRendersWithoutTheScript() throws Exception {
        // A new tab, or a browser without the script, still gets the page with the dialog open.
        mockMvc.perform(get("/asset-entries")
                        .param("editId", String.valueOf(pump.getId()))
                        .param("classId", String.valueOf(pumps.getId())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-open-on-load=\"true\"")))
                .andExpect(content().string(containsString("ویرایش دارایی")))
                // The pager must not carry the open dialog to the next page.
                .andExpect(content().string(not(containsString("size=25&amp;editId"))));
    }

    @Test
    @WithAppUser(authorities = {"GET:/asset-entries", "POST:/asset-entries/{id}", "CAP:SCOPE_PLANT_WIDE"})
    void savingReturnsToTheSameFilteredPage() throws Exception {
        // The Referer of a save from the dialog is the list page the user filtered.
        String list = "/asset-entries?q=EDIT-PUMP-" + stamp + "&classId=" + pumps.getId() + "&size=100";
        mockMvc.perform(post("/asset-entries/{id}", pump.getId()).with(csrf())
                        .header("Referer", "http://localhost" + list + "&editId=" + pump.getId())
                        .param("assetCode", pump.getAssetCode())
                        .param("assetName", "Edited pump")
                        .param("classId", String.valueOf(pumps.getId()))
                        .param("subFunctionId", String.valueOf(pump.getSubFunctionId()))
                        .param("active", "true"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(list));

        assertThat(assetEntryRepository.findById(pump.getId()).orElseThrow().getAssetName())
                .isEqualTo("Edited pump");
    }

    // ---------------------------------------------------------------- fixture

    private AssetClass assetClass(String name) {
        long now = System.currentTimeMillis();
        AssetClass c = new AssetClass();
        c.setName(name);
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        return assetClassRepository.saveAndFlush(c);
    }

    private AssetEntry asset(String code, String name, AssetClass cls) {
        long now = System.currentTimeMillis();
        SubFunction sf = new SubFunction();
        sf.setCode("SF-" + code);
        sf.setName("SF " + name);
        sf.setTag("TAG-" + code);
        sf.setCreatedAt(now);
        sf.setUpdatedAt(now);
        sf = subFunctionRepository.saveAndFlush(sf);

        AssetEntry a = new AssetEntry();
        a.setAssetCode(code);
        a.setAssetName(name);
        a.setClassId(cls.getId());
        a.setSubFunctionId(sf.getId());
        a.setActive(true);
        a.setCreatedAt(now);
        a.setUpdatedAt(now);
        return assetEntryRepository.saveAndFlush(a);
    }
}
