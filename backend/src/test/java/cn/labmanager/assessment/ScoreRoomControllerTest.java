package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import cn.labmanager.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.time.Duration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.junit.jupiter.api.Test;

class ScoreRoomControllerTest {
  final Database db=mock(Database.class);
  final AccessControl access=mock(AccessControl.class);
  final AssessmentDisplayController boards=mock(AssessmentDisplayController.class);
  final HttpServletRequest client=mock(HttpServletRequest.class);
  final StringRedisTemplate redis=mock(StringRedisTemplate.class);
  final ScoreRoomController ctrl=new ScoreRoomController(db,access,boards,redis,true,"test");
  @Test void concurrentCollisionsCannotIssueDuplicateCodes() throws Exception {
    var issued=ConcurrentHashMap.<String>newKeySet();
    var pool=Executors.newFixedThreadPool(12);
    var id=new AtomicInteger(1);
    try{
      var tasks=new ArrayList<Callable<Void>>();
      for(int i=0;i<200;i++)tasks.add(()->{
        AtomicInteger calls=new AtomicInteger();
        ScoreRoomController.allocate(()->calls.getAndIncrement()==0?0:id.getAndIncrement(),
        code->{if(!issued.add(code))throw new DuplicateKeyException("reserved");});
        return null;
      });
      for(var result:pool.invokeAll(tasks))result.get();
      assertEquals(200,issued.size());assertTrue(issued.contains("000000"));
      assertTrue(issued.stream().allMatch(c->c.matches("[0-9]{6}")));
      assertThrows(BusinessException.class,()->ScoreRoomController.allocate(()->0,c->{throw new DuplicateKeyException("full");}));
    }finally{pool.shutdownNow();}
  }
  @Test void redisCollisionThenOutage(){
    ValueOperations<String,String> ops=mock(ValueOperations.class);
    when(redis.opsForValue()).thenReturn(ops);
    when(ops.setIfAbsent(anyString(),eq("id"),eq(Duration.ofMinutes(3)))).thenReturn(false).thenThrow(new RedisConnectionFailureException("offline"));
    assertFalse(ctrl.reserve("000100","id"));assertTrue(ctrl.reserve("000100","id"));
    when(access.user()).thenReturn(new CurrentUser(2L,"teacher","教师","teacher",false,false));
    ctrl.command(5L,new ScoreRoomController.Command("issue","",true));
    verify(db).execute(startsWith("INSERT INTO score_projection_codes"),matches("[0-9]{6}"),eq("2:5"),eq(2L),eq(5L),anyString(),anyLong(),eq(1));
  }
  @Test void conditionalClaimAndSwitch(){
    when(db.list(contains("WHERE code=? FOR UPDATE"),eq("001234"))).thenReturn(List.of(Map.of("generation","g")));
    when(db.execute(contains("token_hash IS NULL AND expires_ms>?"),anyString(),anyLong(),eq("001234"),anyLong())).thenReturn(1,0);
    var command=new ScoreRoomController.Join("001234");
    String old="x".repeat(43);
    var token=ctrl.join(command,old,client).getBody().token();
    assertEquals(43,token.length());
    assertThrows(BusinessException.class,()->ctrl.join(command,old,client));
    verify(db,times(1)).execute(contains("SET slot=NULL, token_hash=NULL WHERE token_hash=?"),anyString());
    assertThrows(BusinessException.class,()->ctrl.join(new ScoreRoomController.Join("ABCDEF"),null,client));
    assertThrows(BusinessException.class,()->ctrl.read("001234"));
    assertThrows(BusinessException.class,()->ctrl.read(token));
  }
  @Test void rateLimit(){
    for(int i=0;i<10;i++) assertThrows(BusinessException.class,()->ctrl.join(new ScoreRoomController.Join("000001"),null,client));
    assertEquals(429,assertThrows(BusinessException.class,()->ctrl.join(new ScoreRoomController.Join("000002"),null,client)).getStatus().value());
  }
  @Test void maskedAndPaused(){
    var row=new HashMap<String,Object>(Map.of("owner_id","1","publication_id","5","generation","abc","paused",1,"masked",1));
    when(db.list(contains("WHERE token_hash=?"),anyString(),anyLong())).thenReturn(List.of(row));
    String token="b".repeat(43);
    assertEquals("paused",ctrl.read(token).getBody().state());verifyNoInteractions(boards);
    row.put("paused",0);
    when(db.count(contains("WHERE token_hash=?"),anyString(),anyLong(),eq(1))).thenReturn(1L);
    assertEquals("active",ctrl.read(token).getBody().state());verify(boards).snapshot(5L,1L,true);
  }
  @Test void unauthorized(){
    doThrow(new BusinessException("deny")).when(boards).requirePublicationAccess(3L);
    assertThrows(BusinessException.class,()->ctrl.command(3L,new ScoreRoomController.Command("issue","",true)));
    verifyNoInteractions(db,redis);
  }
}
