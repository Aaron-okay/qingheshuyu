package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.schedule.ScheduleService;
import cn.labmanager.security.AccessControl;
import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.dao.DataAccessException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.Consumer;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
class ScoreRoomController {
  private final Database db;
  private final AccessControl access;
  private final AssessmentDisplayController boards;
  private final SecureRandom random = new SecureRandom();
  private final Map<String,ArrayDeque<Long>> attempts = new HashMap<>();
  private final ArrayDeque<Long> global = new ArrayDeque<>();
  private static final String CONTROL="/api/assessment/publications/{publication}/projection";
  private static final String SELECT="SELECT code,generation,owner_id,publication_id,expires_ms,token_hash,masked,paused FROM score_projection_codes ";
  private static final String RETIRE="UPDATE score_projection_codes SET slot=NULL, token_hash=NULL WHERE ";
  private final StringRedisTemplate redis;
  private final String prefix;
  private volatile long retryRedis;
  ScoreRoomController(Database db, AccessControl access, AssessmentDisplayController boards,
      StringRedisTemplate redis, @Value("${app.leaderboard.redis-enabled}") boolean enabled,
      @Value("${app.leaderboard.redis-namespace}") String namespace) {
    this.redis=enabled?redis:null;this.prefix=namespace+":projection:v1:";
    this.db=db;this.access=access;this.boards=boards;
  }
  record Command(String action,String generation,boolean masked) {}
  record Status(String state,String code,String generation,boolean masked,Instant until,Instant now) {}
  record Join(String code) {}
  record Device(String token) {}
  record Screen(String state,String generation,AssessmentDisplayController.Snapshot data) {}
  private static <T> ResponseEntity<T> reply(T value) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
  }
  private static long number(Map<String,Object> row,String key){return Long.parseLong(row.get(key).toString());}
  private static boolean flag(Map<String,Object> row,String key){
    return Boolean.TRUE.equals(row.get(key))||"1".equals(String.valueOf(row.get(key)));
  }
  private static String slot(long owner,long publication){return owner+":"+publication;}
  private Status status(String slot){
    var rows=db.list(SELECT+"WHERE slot=?",slot);
    var now=Instant.now();
    if(rows.isEmpty()||number(rows.get(0),"expires_ms")<=now.toEpochMilli())
      return new Status("idle","","",true,null,now);
    var row=rows.get(0);
    boolean waiting=row.get("token_hash")==null;
    return new Status(waiting?"waiting":flag(row,"paused")?"paused":"active",
        waiting?row.get("code").toString():"",row.get("generation").toString(),flag(row,"masked"),
        Instant.ofEpochMilli(number(row,"expires_ms")),now);
  }
  @GetMapping(CONTROL)
  public ResponseEntity<Status> inspect(@PathVariable long publication){
    boards.requirePublicationAccess(publication);
    return reply(status(slot(access.user().id(),publication)));
  }

  // Redis only pre-reserves a candidate. Never grant projection access from a cache hit.
  boolean reserve(String digits,String generation){
    if(redis==null||System.currentTimeMillis()<retryRedis)return true;
    try{
      return !Boolean.FALSE.equals(redis.opsForValue().setIfAbsent(
          prefix+ScheduleService.digest(digits),generation,Duration.ofMinutes(3)));
    }catch(DataAccessException ex){
      retryRedis=System.currentTimeMillis()+5000;
      return true;
    }
  }
  // The primary key arbitrates between all teachers and processes, even across restarts.
  static void allocate(IntSupplier source, Consumer<String> insert){
    for(int i=0;i<32;i++){
      String digits=String.format(Locale.ROOT,"%06d",source.getAsInt());
      try{insert.accept(digits);return;}catch(DuplicateKeyException conflict){ /* reserve a different number */ }
    }
    throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,"暂时无法分配唯一投屏码，请稍后重试");
  }
  @PostMapping(CONTROL)
  @Transactional(isolation=Isolation.READ_COMMITTED)
  public ResponseEntity<Status> command(@PathVariable long publication,@RequestBody Command cmd){
    boards.requirePublicationAccess(publication);
    long owner=access.user().id();
    String slot=slot(owner,publication);
    db.one("SELECT id FROM assessment_publications WHERE id=? FOR UPDATE",publication);
    db.list("SELECT generation FROM score_projection_codes WHERE slot=? FOR UPDATE",slot);
    Status s=status(slot);
    String action=Objects.toString(cmd.action(),"");
    if(!s.generation().equals(cmd.generation()))throw new BusinessException("投屏状态已改变，请刷新后再试");
    if("issue".equals(action)){
      if(!Set.of("idle","waiting").contains(s.state()))throw new BusinessException("请先停止当前投屏");
      long now=System.currentTimeMillis();
      db.execute("DELETE FROM score_projection_codes WHERE expires_ms<=?",now);
      db.execute(RETIRE+"slot=?",slot);
      String generation=UUID.randomUUID().toString();
      allocate(()->random.nextInt(1000000),code->{
        if(!reserve(code,generation))throw new DuplicateKeyException("Reserved");
        db.execute(
        "INSERT INTO score_projection_codes(code,slot,owner_id,publication_id,generation,expires_ms,masked) VALUES(?,?,?,?,?,?,?)",
        code,slot,owner,publication,generation,now+180000,cmd.masked()?1:0);});
    }else{
      if("idle".equals(s.state()))throw new BusinessException("投屏已结束");
      if("stop".equals(action))db.execute(RETIRE+"slot=?",slot);
      else {
        if("waiting".equals(s.state()))throw new BusinessException("请先在大屏输入投屏码");
        switch(action){
          case "pause","resume" -> db.execute("UPDATE score_projection_codes SET paused=? WHERE slot=?","pause".equals(action)?1:0,slot);
          case "privacy" -> db.execute("UPDATE score_projection_codes SET masked=? WHERE slot=?",cmd.masked()?1:0,slot);
          case "extend" -> db.execute("UPDATE score_projection_codes SET expires_ms=expires_ms+1800000 WHERE slot=?",slot);
          default -> throw new BusinessException("操作无效");
        }
      }
    }
    access.audit("projection_"+action,"assessment_publication",publication);
    return reply(status(slot));
  }
  private static void prune(ArrayDeque<Long> q,long now){
    while(!q.isEmpty()&&q.peekFirst()<=now-60000)q.removeFirst();
  }
  private synchronized void rateLimit(String ip){
    long now=System.currentTimeMillis();
    prune(global,now);
    attempts.values().removeIf(q->{prune(q,now);return q.isEmpty();});
    if(global.size()>=60||attempts.getOrDefault(ip,new ArrayDeque<>()).size()>=10)
      throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS,"操作频繁，请一分钟后重试");
    global.addLast(now);attempts.computeIfAbsent(ip,k->new ArrayDeque<>()).addLast(now);
  }
  private static boolean valid(String token){return token!=null&&token.matches("[A-Za-z0-9_-]{43}");}
  @PostMapping("/api/display/room/join")
  @Transactional(isolation=Isolation.READ_COMMITTED)
  public ResponseEntity<Device> join(@RequestBody Join input,
      @RequestHeader(value="X-Projection-Token",required=false) String previous,HttpServletRequest client){
    rateLimit(client.getRemoteAddr());
    if(input.code()==null||!input.code().matches("[0-9]{6}"))throw new BusinessException("请输入 6 位数字");
    byte[] bytes=new byte[32];random.nextBytes(bytes);
    String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    var rows=db.list("SELECT generation FROM score_projection_codes WHERE code=? FOR UPDATE",input.code());
    long now=System.currentTimeMillis();
    if(rows.isEmpty()||db.execute("UPDATE score_projection_codes SET token_hash=?,expires_ms=? WHERE code=? "+
        "AND slot IS NOT NULL AND token_hash IS NULL AND expires_ms>?",
        ScheduleService.digest(token),now+5400000,input.code(),now)!=1)
      throw new BusinessException("投屏码无效、已使用或已过期");
    if(valid(previous))db.execute(RETIRE+"token_hash=?",ScheduleService.digest(previous));
    return reply(new Device(token));
  }
  private BusinessException missing(){return new BusinessException(HttpStatus.NOT_FOUND,"投屏已结束");}
  // PairedRoomController dispatches both kinds of display token.
  @Transactional(readOnly=true,isolation=Isolation.READ_COMMITTED)
  public ResponseEntity<Screen> read(@RequestHeader(value="X-Projection-Token",required=false) String token){
    if(!valid(token))throw missing();
    String hash=ScheduleService.digest(token);
    var rows=db.list(SELECT+"WHERE token_hash=? AND slot IS NOT NULL AND expires_ms>?",hash,System.currentTimeMillis());
    if(rows.isEmpty())throw missing();
    var r=rows.get(0);
    String generation=r.get("generation").toString();
    if(flag(r,"paused"))return reply(new Screen("paused",generation,null));
    boolean masked=flag(r,"masked");
    var data=boards.snapshot(number(r,"publication_id"),number(r,"owner_id"),masked);
    if(db.count("SELECT COUNT(*) FROM score_projection_codes WHERE token_hash=? AND expires_ms>? AND paused=0 AND masked=?",
        hash,System.currentTimeMillis(),masked?1:0)!=1)return reply(new Screen("paused",generation,null));
    return reply(new Screen("active",generation,data));
  }
}
