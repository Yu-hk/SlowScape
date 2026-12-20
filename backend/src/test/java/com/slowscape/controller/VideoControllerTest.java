package com.slowscape.controller;
import com.slowscape.config.*;
import com.slowscape.service.*;
import com.slowscape.repo.CommentRepo;
import com.slowscape.model.VideoAsset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@WebMvcTest(VideoController.class) @Import({SecurityConfig.class,JwtAuthenticationFilter.class})
class VideoControllerTest {
 @Autowired MockMvc mvc; @MockBean LibraryService library; @MockBean GenerationService generation;
 @MockBean CommentRepo comments; @MockBean FavoriteService favorites; @MockBean AuthService authService; @MockBean MetricsService metrics;
 void auth(){when(authService.verifyToken("alice")).thenReturn(new AuthService.UserProfile("alice","Alice","a@example.test","user"));}
 @Test void visitorsCanReadOnlyPublicLibraryVideo() throws Exception {
  var a=new VideoAsset();a.setVideo_id("public");when(generation.getVideo("public",null)).thenReturn(a);
  mvc.perform(get("/api/v1/videos/library/public")).andExpect(status().isOk());
  mvc.perform(get("/api/v1/videos/library/private")).andExpect(status().isNotFound());
  mvc.perform(get("/api/v1/videos/private")).andExpect(status().isUnauthorized());
 }
 @Test void anonymousFavoritesAndManagementAreProtected() throws Exception {
  mvc.perform(get("/api/v1/videos/favorites")).andExpect(status().isUnauthorized());
  mvc.perform(put("/api/v1/videos/a/favorite")).andExpect(status().isUnauthorized());
  mvc.perform(delete("/api/v1/videos/a")).andExpect(status().isUnauthorized());
 }
 @Test void favoriteUsesAuthenticatedOwnerAndIsIdempotentPut() throws Exception {
  auth();when(favorites.set("alice","a",true)).thenReturn(true);
  mvc.perform(put("/api/v1/videos/a/favorite").header("Authorization","Bearer alice")).andExpect(status().isOk());
  verify(favorites).set("alice","a",true);
 }
 @Test void renameCannotCrossOwnershipAndValidatesTitle() throws Exception {
  auth();mvc.perform(patch("/api/v1/videos/bobs-work").header("Authorization","Bearer alice").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"新名称\"}"))
   .andExpect(status().isNotFound());verify(generation).renameVideo("bobs-work","alice","新名称");
  mvc.perform(patch("/api/v1/videos/a").header("Authorization","Bearer alice").contentType(MediaType.APPLICATION_JSON).content("{\"title\":\" \"}"))
   .andExpect(status().isBadRequest());
 }
}
