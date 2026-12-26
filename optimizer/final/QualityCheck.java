package mm;
public class QualityCheck {
    public static void main(String[] args){
        System.out.println(Season.HEADER);
        int start=Integer.parseInt(args[0]),count=Integer.parseInt(args[1]);
        for(int seed=start;seed<start+count;seed++)
            for(int i=2;i<args.length;i++)
                System.out.println(new Season(seed,200,Season.Mode.valueOf(args[i]),12).run(25).getLast());
    }
}
