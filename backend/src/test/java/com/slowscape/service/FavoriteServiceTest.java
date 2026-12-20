package com.slowscape.service;
import com.slowscape.entity.*;
import com.slowscape.repo.*;
import com.slowscape.model.VideoAsset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
@DataJpaTest(properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop","spring.jpa.database-platform=org.hibernate.dialect.H2Dialect"})
@Import(FavoriteService.class)
class FavoriteServiceTest {
 @Autowired FavoriteService service; @Autowired FavoriteRepo favorites; @Autowired UserRepo users;
 @MockBean GenerationService generation;
 private void user(String id){users.saveAndFlush(new UserEntity(id,id,id+"@example.test","hash"));}
 @Test void favoritesAreIdempotentAndIsolatedByUser(){
  user("alice");user("bob");var video=new VideoAsset();video.setVideo_id("shared");
  when(generation.getVideo("shared","alice")).thenReturn(video);when(generation.getVideo("shared","bob")).thenReturn(video);
  assertThat(service.set("alice","shared",true)).isTrue();assertThat(service.set("alice","shared",true)).isTrue();
  assertThat(favorites.count()).isEqualTo(1);assertThat(service.list("bob",1,100).get("items")).isEqualTo(List.of());
  assertThat(service.set("bob","shared",true)).isTrue();assertThat(favorites.count()).isEqualTo(2);
  service.set("alice","shared",false);assertThat(favorites.existsByOwnerIdAndVideoId("bob","shared")).isTrue();
 }
 @Test void inaccessibleGeneratedVideoCannotBeFavorited(){user("alice");assertThat(service.set("alice","bobs-private",true)).isFalse();assertThat(favorites.count()).isZero();}
}
