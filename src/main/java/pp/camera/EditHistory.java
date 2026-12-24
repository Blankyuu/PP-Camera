package pp.camera;

import java.util.ArrayList;
import java.util.Objects;

/** Keeps parameter snapshots only. Move the cursor after a successful preview. */
final class EditHistory<T> {
    private final ArrayList<T> entries=new ArrayList<>();
    private int cursor=-1;

    void clear(){entries.clear();cursor=-1;}

    T adjacent(int direction){
        if(direction!=1&&direction!=-1)throw new IllegalArgumentException();
        int i=cursor+direction;
        return i>=0&&i<entries.size()?entries.get(i):null;
    }

    void commit(T state,int direction){
        Objects.requireNonNull(state);
        if(direction!=0){
            if(!state.equals(adjacent(direction)))throw new IllegalStateException();
            cursor+=direction;
            return;
        }
        if(cursor>=0&&entries.get(cursor).equals(state))return;
        entries.subList(cursor+1,entries.size()).clear();
        entries.add(state);
        if(entries.size()>33)entries.removeFirst();
        cursor=entries.size()-1;
    }
}
