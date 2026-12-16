package dev.campuspocket.app;

import java.util.Random;

public final class TrainingSafetyCheck {
    static int checks;
    static void require(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }
    static TrainingSafety started() {
        TrainingSafety s=new TrainingSafety();
        s.start(1000,"ROUTE");
        s.observe("pageA");
        return s;
    }
    public static void main(String[] args) {
        TrainingSafety s=started();
        TrainingSafety.Ticket first=s.ticket(1000,3000);
        require(s.current(first,1200),"initial request");
        s.observe("pageB");
        require(!s.current(first,1300),"stale page");
        s.observe("pageA");
        require(!s.current(first,1400),"A-B-A cannot revive");
        TrainingSafety.Ticket phase=s.ticket(1400,3000);
        s.enter("WAIT_RECORD",1500);
        require(!s.current(phase,1600),"stale phase");
        require(s.phaseAge(2000)==500,"phase-local timer");
        s.enter("WAIT_RECORD",3000);
        require(s.phaseAge(3000)==1500,"same phase cannot renew timer");
        TrainingSafety.Ticket action=s.ticket(3000,1000);
        require(!s.takeAction("mic",3000,250,true),"hold owner blocks action");
        require(s.takeAction("mic",3000,250,false),"one action");
        require(!s.current(action,3001),"prior action callback invalidated");
        require(!s.takeAction("other",3100,250,false),"gesture quiet interval");
        require(s.takeAction("other",3250,250,false),"next action after settle");
        TrainingSafety.Ticket timeout=s.ticket(3300,100);
        require(!s.current(timeout,3401),"request expiration");
        TrainingSafety.Ticket stopped=s.ticket(3400,1000);
        s.stop();
        require(!s.current(stopped,3401),"terminal invalidates");
        require(!s.takeAction("tap",3500,0,false),"terminal action blocked");
        require(!s.takeModel(3500),"terminal model blocked");
        s.start(4000,"ROUTE"); s.observe("pageA");
        require(!s.current(stopped,4001),"new session cannot revive");
        s=started();
        for(int i=0;i<8;i++) require(s.takeAction("same",1000+i*10,0,false),"repeat within cap");
        require(!s.takeAction("same",1100,0,false),"repeat capped");
        for(int i=0;i<TrainingSafety.MODEL_LIMIT;i++) require(s.takeModel(2000),"model budget");
        require(!s.takeModel(2000),"model exhausted");
        for(int i=0;i<TrainingSafety.VISION_LIMIT;i++) require(s.takeVision(2000),"vision budget");
        require(!s.takeVision(2000),"vision exhausted");
        s=started();
        for(int i=0;i<TrainingSafety.ACTION_LIMIT;i++) require(s.takeAction("a"+i,1100+i,0,false),"action budget");
        require("action_budget".equals(s.expired(2000)),"hard action limit");
        s=started();
        s.progress("step3:1",1000);
        for(int i=1;i<=40;i++) {
            long now=1000+i*10000L;
            s.enter(i%2==0?"ROUTE":"WAIT_RESULT",now);
            s.observe(i%2==0?"A":"B");
            s.progress("step3:1",now);
        }
        require("no_verified_progress".equals(s.expired(401000)),"oscillation cannot renew progress");
        s=started();
        require("phase_deadline:ROUTE".equals(s.expired(36000)),"absolute phase cap");
        s=started();
        // Property check: arbitrary late events after cancellation never revive a ticket.
        Random rng=new Random(5001);
        for(int i=0;i<250;i++) {
            s.stop(); s.start(1000,"ROUTE"); s.observe("a");
            TrainingSafety.Ticket old=s.ticket(1000,100000);
            if(rng.nextBoolean()) s.observe("b");
            else s.enter("WAIT_RECORD",1001);
            require(!s.current(old,1002),"random stale event");
            s.stop();
            require(!s.takeAction("late",1003,0,false),"random terminal action");
        }
        System.out.println("TrainingSafetyCheck PASS ("+checks+" assertions)");
    }
}
