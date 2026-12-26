package mm.api;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueueRecoveryTest {
    @Test void redisFailureDoesNotAbortAdmissionOrSubsequentQueueProbe() {
        var redis=mock(StringRedisTemplate.class);
        when(redis.opsForZSet()).thenThrow(new RedisConnectionFailureException("test outage"));
        var index=new QueueIndex(redis,"isolated");
        TransactionSynchronizationManager.initSynchronization();
        try {
            index.add(UUID.randomUUID(),1);
            assertEquals(100,index.batchTarget(100,10));
            TransactionSynchronizationManager.getSynchronizations().forEach(
                    callback->callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            verify(redis,times(1)).opsForZSet();
        } finally {TransactionSynchronizationManager.clearSynchronization();}
    }
}
