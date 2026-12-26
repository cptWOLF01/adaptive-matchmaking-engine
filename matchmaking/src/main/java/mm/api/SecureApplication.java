package mm.api;

/** Only the supervisor may launch release services. */
public final class SecureApplication {
    private SecureApplication(){}
    public static void main(String[] args){
        var token=System.getenv("MM_INTERNAL_KEY");
        if(token==null||!token.matches("[a-f0-9]{64}"))
            throw new IllegalStateException("Launch through phase25-server.mjs");
        System.setProperty("mm.release","true");
        Application.main(args);
    }
}
