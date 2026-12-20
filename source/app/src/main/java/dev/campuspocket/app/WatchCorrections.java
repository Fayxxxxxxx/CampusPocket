package dev.campuspocket.app;

import java.util.ArrayList;
import java.util.List;

/** 订正页的可编辑框序号不等于原空号。索引始终包含已答对的只读框。 */
final class WatchCorrections {
    final List<String> values=new ArrayList<>();
    final List<Integer> targets=new ArrayList<>();
    final List<Boolean> visible=new ArrayList<>();

    void add(String value,boolean writable,boolean shown) {
        if(writable) targets.add(values.size());
        values.add(value==null ? "" : value.trim());
        visible.add(shown);
    }
    boolean valid() { return !targets.isEmpty() && values.size()<=30; }
    boolean sameLayout(WatchCorrections other) {
        if(other==null || values.size()!=other.values.size() || !targets.equals(other.targets)) return false;
        for(int i=0;i<values.size();i++)
            if(!targets.contains(i) && !values.get(i).equals(other.values.get(i))) return false;
        return true;
    }
    boolean verified(WatchCorrections current,List<String> answers) {
        if(!valid() || !sameLayout(current) || answers.size()!=targets.size()) return false;
        for(int i=0;i<targets.size();i++)
            if(answers.get(i).isEmpty() || !answers.get(i).equalsIgnoreCase(current.values.get(targets.get(i)))) return false;
        return true;
    }
    String numbers() {
        List<Integer> numbers=new ArrayList<>();
        for(int t:targets) numbers.add(t+1);
        return numbers.toString();
    }
}
