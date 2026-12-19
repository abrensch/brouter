package btools.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BRouterTest {
  @Test
  public void extractsLonlatsFollowedByAnotherParameter() {
    assertEquals("8.7,50.0|8.8,50.1", BRouter.extractLonlats("lonlats=8.7,50.0|8.8,50.1&profile=trekking"));
  }

  @Test
  public void extractsLonlatsWhenItIsTheLastParameter() {
    assertEquals("8.7,50.0|8.8,50.1", BRouter.extractLonlats("profile=trekking&lonlats=8.7,50.0|8.8,50.1"));
  }

  @Test
  public void extractsLonlatsWhenItIsTheOnlyParameter() {
    assertEquals("8.7,50.0|8.8,50.1", BRouter.extractLonlats("lonlats=8.7,50.0|8.8,50.1"));
  }

  @Test
  public void rejectsMissingLonlatsWithClearMessage() {
    IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> BRouter.extractLonlats("profile="));
    assertTrue(ex.getMessage().contains("lonlats"));
  }
}
