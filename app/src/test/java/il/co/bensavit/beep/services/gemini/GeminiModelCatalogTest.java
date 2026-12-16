package il.co.bensavit.beep.services.gemini;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class GeminiModelCatalogTest {

  @Test
  public void getSelectableModelIds_filtersAndNormalizesDiscoveredModels() {
    List<String> discoveredModels = Arrays.asList(
        "models/gemini-2.0-flash",
        "gemini-2.0-flash",
        "gemini-flash-latest",
        "gemini-2.0-pro",
        "other-provider-flash",
        "auto",
        null
    );

    List<String> selectableModels =
        GeminiModelCatalog.INSTANCE.getSelectableModelIds(discoveredModels);

    assertEquals(Arrays.asList("gemini-2.0-flash", "gemini-flash-latest"), selectableModels);
  }

  @Test
  public void getSelectableModelIds_returnsEmptyListForNoDiscoveredModels() {
    assertEquals(
        Collections.emptyList(),
        GeminiModelCatalog.INSTANCE.getSelectableModelIds(Collections.emptyList()));
  }
}
