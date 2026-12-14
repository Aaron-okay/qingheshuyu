package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

class PairedRoomControllerTest {
  @Test
  void retriesReservedCodesAndRecognizesPairingToken() {
    var db = mock(Database.class);
    var codes = mock(ScoreRoomController.class);
    var boards = mock(AssessmentDisplayController.class);
    var pairing = new PairedRoomController(db, mock(AccessControl.class), boards, codes);
    when(codes.reserve(anyString(), anyString())).thenReturn(false, true, true);
    when(db.execute(startsWith("INSERT INTO score_projection_codes"), anyString(), anyString(), anyLong()))
        .thenThrow(new DuplicateKeyException("occupied")).thenReturn(1);
    var ticket = pairing.code().getBody();
    assertNotNull(ticket);
    assertTrue(ticket.code().matches("[0-9]{6}"));
    verify(codes, times(3)).reserve(anyString(), anyString());
    var response = (PairedRoomController.Screen)pairing.read(ticket.token()).getBody();
    assertEquals("pair", response.state());
    assertNull(response.data());
    verifyNoInteractions(boards);
  }
}
