package cn.labmanager.seating;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

@RestController
@RequestMapping("/api/classes/{classId}/seating/workspace/{roomId}/{layoutId}")
public class SeatWorkspaceController {
  private final Database db;
  private final AccessControl access;
  private final ObjectMapper mapper;
  private final SecretKeySpec key;
  private final SecureRandom random = new SecureRandom();
  private static final String MATCH=" WHERE owner_id=? AND class_id=? AND room_id=? AND layout_id=?";
  public SeatWorkspaceController(Database db, AccessControl access, ObjectMapper mapper,
       @Value("${app.support-key:}") String encoded) throws GeneralSecurityException {
    this.db=db; this.access=access; this.mapper=mapper;
    if(encoded.isBlank()){key=null;return;}
    Mac derive=Mac.getInstance("HmacSHA256");
    derive.init(new SecretKeySpec(Base64.getDecoder().decode(encoded),"HmacSHA256"));
    key=new SecretKeySpec(derive.doFinal("qh-seat-workspace:v1".getBytes(StandardCharsets.UTF_8)),"AES");
  }

  private long authorize(long classId,long roomId,long layoutId,long account){
    var u=access.user();
    if(u.id()!=account || !Set.of("admin","teacher").contains(u.role()))
      throw new BusinessException(HttpStatus.FORBIDDEN,"账号已变更，请刷新页面");
    access.classAccess(classId);
    if(db.count("SELECT COUNT(*) FROM room_layout_versions v JOIN rooms r ON v.room_id=r.id WHERE v.id=? AND r.id=? AND r.kind='lab' AND r.status='active' AND v.status='published'",layoutId,roomId)!=1)
      throw new BusinessException(HttpStatus.CONFLICT,"布局已变更，请重新载入");
    if(key==null)throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,"排座同步加密未配置");
    return u.id();
  }
  private byte[] crypt(int mode,byte[] nonce,byte[] input,long... scope) throws GeneralSecurityException {
    Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
    c.init(mode,key,new GCMParameterSpec(128,nonce));
    c.updateAAD(Arrays.toString(scope).getBytes(StandardCharsets.UTF_8));
    return c.doFinal(input);
  }
  private static void check(boolean ok){
    if(!ok)throw new BusinessException("排座数据格式或容量不符合要求，请保留本机副本");
  }
  private static void id(JsonNode v){check(v.isTextual()&&v.asText().matches("[1-9][0-9]{0,18}"));}
  private static void ids(JsonNode a){
    check(a.isArray()&&a.size()<=1000);
    for(var x:a)id(x);
  }
  private static void validate(JsonNode data){
    check(data.isObject()&&data.size()==3);
    ids(data.path("locks"));
    var rules=data.path("rules");
    var variants=data.path("variants");
    check(rules.isArray()&&rules.size()<=500&&variants.isArray()&&variants.size()<=500);
    for(var r:rules){
      check(r.isObject()&&r.size()==4);
      id(r.path("a"));ids(r.path("zone"));
      String kind=r.path("kind").asText();
      check(Set.of("前排","指定区域","同桌","分开").contains(kind));
      if(kind.equals("同桌")||kind.equals("分开")){
        id(r.path("b"));check(!r.get("a").equals(r.get("b")));
      }else check("".equals(r.path("b").textValue()));
    }
    for(var v:variants){
      var name=v.path("name");var s=v.path("snap");
      check(v.isObject()&&v.size()==(v.has("auto")?3:2)&&(!v.has("auto")||v.get("auto").isBoolean()));
      check(name.isTextual()&&!name.asText().isBlank()&&name.asText().length()<=160&&s.isObject()&&s.size()==2);
      ids(s.path("locks"));
      var pairs=s.path("pairs");check(pairs.isArray()&&pairs.size()<=1000);
      Set<String> people=new HashSet<>(), seats=new HashSet<>();
      for(var p:pairs){
        check(p.isArray()&&p.size()==2);id(p.get(0));id(p.get(1));
        check(people.add(p.get(0).asText())&&seats.add(p.get(1).asText()));
      }
    }
  }
  @GetMapping
  public ResponseEntity<Map<String,Object>> read(@PathVariable long classId,@PathVariable long roomId,
       @PathVariable long layoutId,@RequestParam long account) throws Exception {
    long owner=authorize(classId,roomId,layoutId,account);
    var rows=db.list("SELECT revision,nonce,payload FROM seating_workspaces"+MATCH,owner,classId,roomId,layoutId);
    Map<String,Object> result=new HashMap<>();
    result.put("revision",0);
    if(!rows.isEmpty()){
      var r=rows.get(0);long rev=((Number)r.get("revision")).longValue();
      var clear=crypt(Cipher.DECRYPT_MODE,(byte[])r.get("nonce"),(byte[])r.get("payload"),owner,classId,roomId,layoutId,rev);
      result.put("revision",rev);result.put("state",mapper.readTree(clear));
    }
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
  }
  @PutMapping
  @Transactional(rollbackFor=Exception.class)
  public Map<String,Long> write(@PathVariable long classId,@PathVariable long roomId,
       @PathVariable long layoutId,@RequestParam long account,@RequestBody JsonNode body) throws Exception {
    long owner=authorize(classId,roomId,layoutId,account);
    var version=body.path("revision");check(version.isIntegralNumber()&&version.canConvertToInt()&&version.asInt()>=0);
    long rev=version.asLong();
    var data=body.path("state");validate(data);
    byte[] clear=mapper.writeValueAsBytes(data);check(clear.length<=800000);
    byte[] nonce=new byte[12];random.nextBytes(nonce);
    var payload=crypt(Cipher.ENCRYPT_MODE,nonce,clear,owner,classId,roomId,layoutId,rev+1);
    int changed;
    try{
      changed = rev==0
        ?db.execute("INSERT INTO seating_workspaces(owner_id,class_id,room_id,layout_id,revision,nonce,payload) VALUES(?,?,?,?,1,?,?)",owner,classId,roomId,layoutId,nonce,payload)
        :db.execute("UPDATE seating_workspaces SET revision=revision+1,nonce=?,payload=?"+MATCH+" AND revision=?",nonce,payload,owner,classId,roomId,layoutId,rev);
    }catch(DuplicateKeyException e){changed=0;}
    if(changed!=1)throw new BusinessException(HttpStatus.CONFLICT,"其他设备已更新排座设置，请先同步");
    return Map.of("revision",rev+1);
  }
}
