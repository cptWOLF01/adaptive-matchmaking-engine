package mm;
import java.util.*;
import static mm.Engine.*;
public class SplitReplay {
    public static void main(String[] args){
        for(int size=1;size<=5;size++)for(int seed=0;seed<30;seed++){
            Random rng=new Random(seed);
            var queue=new ArrayList<Party>();
            for(int id=0;id<60;){
                int count=seed%2==0?1:1+rng.nextInt(size);
                var members=new ArrayList<Player>();
                for(int i=0;i<count;i++)members.add(new Player(id++,
                    new Rating(seed%3==0?1500:1200+rng.nextInt(700),60+rng.nextInt(200)),40));
                queue.add(new Party(rng.nextInt(4),members));
            }
            System.out.println(competitive(queue,30,size,100));
        }
    }
}
