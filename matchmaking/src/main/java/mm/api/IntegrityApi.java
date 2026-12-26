package mm.api;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/integrity")
@ConditionalOnProperty(name="mm.integrity.enabled",havingValue="true")
public class IntegrityApi {
    private final IntegrityStore store;
    private final byte[] key;
    IntegrityApi(IntegrityStore store,@Value("${mm.integrity.key:}") String key,
                 @Value("${mm.telemetry.key:}") String gameKey){
        if(key.isBlank()||gameKey.isBlank()||key.equals(gameKey))
            throw new IllegalArgumentException("Set separate game and integrity review keys");
        this.store=store;
        this.key=key.getBytes(StandardCharsets.UTF_8);
    }

    private void authorize(String supplied){
        if(!MessageDigest.isEqual(key,supplied.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(FORBIDDEN);
    }

    @GetMapping
    public List<IntegrityStore.Entry> pending(@RequestHeader(value="X-Integrity-Key",defaultValue="") String key,
            @RequestParam(value="after",defaultValue="0") int after,
            @RequestParam(value="limit",defaultValue="25") int limit){
        authorize(key);
        return store.pending(after,limit);
    }

    @GetMapping("/{id}")
    public IntegrityStore.Entry player(@RequestHeader(value="X-Integrity-Key",defaultValue="") String key,
                                      @PathVariable("id") int id){
        authorize(key);
        return store.get(id,false);
    }

    @GetMapping("/{id}/reviews")
    public List<IntegrityStore.Audit> history(@RequestHeader(value="X-Integrity-Key",defaultValue="") String key,
                                              @PathVariable("id") int id){
        authorize(key);
        return store.audit(id);
    }

    @Transactional
    @PutMapping("/{id}/reviews")
    @ResponseStatus(NO_CONTENT)
    public void review(@RequestHeader(value="X-Integrity-Key",defaultValue="") String key,
                       @PathVariable("id") int id,@RequestBody IntegrityStore.Review review){
        authorize(key);
        store.review(id,review);
    }
}
