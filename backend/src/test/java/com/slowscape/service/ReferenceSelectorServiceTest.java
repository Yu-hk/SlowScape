package com.slowscape.service;
import org.junit.jupiter.api.Test;
import com.slowscape.model.VideoAsset;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
class ReferenceSelectorServiceTest {
 @Test void unconfiguredEmbeddingMatchesTheRequestedSceneDeterministically() {
  var library=mock(LibraryService.class);var embedding=mock(EmbeddingService.class);var config=mock(ConfigService.class);
  when(config.get("feature.r2v.auto-select","true")).thenReturn("true");
  VideoAsset coast=asset("coast","dusk_coast"),forest=asset("forest","rainy_forest");
  when(library.allItems()).thenReturn(List.of(coast,forest));
  when(library.getByPoster("forest")).thenReturn(forest);
  var selector=new ReferenceSelectorService(library,embedding,config);
  assertThat(selector.selectForR2V("雨后的森林",List.of()).get(0)).isEqualTo("forest");
  assertThat(selector.selectForR2V("海浪",List.of()).get(0)).isEqualTo("coast");
  verify(embedding,never()).searchByText(anyString(),any());
 }
 private static VideoAsset asset(String poster,String scene){var a=new VideoAsset();a.setVideo_id(poster);a.setPoster(poster);a.setScene_tags(List.of(scene));return a;}
}
