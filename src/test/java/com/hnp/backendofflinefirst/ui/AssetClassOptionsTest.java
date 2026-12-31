package com.hnp.backendofflinefirst.ui;

import com.hnp.backendofflinefirst.entity.AssetClass;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AssetClassOptionsTest {

    @Test
    void sortedByNameWithASubClassUnderItsParent() {
        assertThat(AssetClassOptions.of(List.of(
                assetClass(1, "یاتاقان", null), assetClass(2, "پمپ", null), assetClass(3, "سانتریفیوژ", 2L),
                assetClass(4, "الکتروموتور", null), assetClass(5, "گیربکس", null), assetClass(6, "چیلر", null))))
                .extracting(AssetClassOptions.Option::label)
                .containsExactly("الکتروموتور", "پمپ", "پمپ › سانتریفیوژ", "چیلر", "گیربکس", "یاتاقان");
    }

    @Test
    void aBrokenParentNeitherHidesAClassNorLoops() {
        assertThat(AssetClassOptions.of(List.of(
                assetClass(1, "a", 2L), assetClass(2, "b", 1L), assetClass(3, "c", 99L))))
                .extracting(AssetClassOptions.Option::label).containsExactly("a › b", "b › a", "c");
    }

    private static AssetClass assetClass(long id, String name, Long parent) {
        AssetClass c = new AssetClass();
        c.setId(id);
        c.setName(name);
        c.setParentId(parent);
        return c;
    }
}
