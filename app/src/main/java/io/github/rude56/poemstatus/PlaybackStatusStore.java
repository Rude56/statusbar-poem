package io.github.rude56.poemstatus;

import android.os.IBinder;
import android.os.RemoteException;

import java.util.List;

import kotlinx.coroutines.flow.FlowKt;
import kotlinx.coroutines.flow.MutableStateFlow;
import kotlinx.coroutines.flow.StateFlow;
import kotlinx.coroutines.flow.StateFlowKt;

final class PlaybackStatusStore {
    private final MutableStateFlow<PoemEngine.State> state = StateFlowKt.MutableStateFlow(null);
    private final StateFlow<PoemEngine.State> observable = FlowKt.asStateFlow(state);
    private final MutableStateFlow<List<String>> icons = StateFlowKt.MutableStateFlow(null);
    private final StateFlow<List<String>> observableIcons = FlowKt.asStateFlow(icons);
    private Session current;

    // null means there is no report from a live SystemUI process.
    StateFlow<PoemEngine.State> state() {
        return observable;
    }

    StateFlow<List<String>> icons() { return observableIcons; }

    synchronized IBinder logSource() {
        return current != null && current.token.isBinderAlive() && state.getValue() != null ? current.token : null;
    }

    synchronized String diagnosticState() {
        if (current == null || !current.token.isBinderAlive()) return "unavailable";
        var phase = state.getValue();
        return phase == null ? PlaybackStatusReporter.NO_WINDOW : phase.name();
    }

    void windowUnavailable(IBinder token) { update(token, null); }

    synchronized void update(IBinder token, PoemEngine.State phase) {
        if (bind(token)) state.setValue(phase);
    }

    synchronized void updateIcons(IBinder token, List<String> keys) {
        if (bind(token)) icons.setValue(keys);
    }

    private boolean bind(IBinder token) {
        if (!token.isBinderAlive()) return false;
        if (current == null || current.token != token) {
            Session next = new Session(token);
            try {
                token.linkToDeath(next, 0);
            } catch (RemoteException ignored) {
                return false;
            }
            Session previous = current;
            current = next;
            if (previous != null) previous.token.unlinkToDeath(previous, 0);
            state.setValue(null);
            icons.setValue(null);
        }
        return true;
    }

    private final class Session implements IBinder.DeathRecipient {
        final IBinder token;

        Session(IBinder token) {
            this.token = token;
        }

        @Override
        public void binderDied() {
            synchronized (PlaybackStatusStore.this) {
                if (current != this) return;
                current = null;
                state.setValue(null);
                icons.setValue(null);
            }
        }
    }
}
