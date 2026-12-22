package com.qcomtoolbox.specsapi.internal;

import com.qcomtoolbox.specsapi.Hardware;
import com.qcomtoolbox.specsapi.Live;

/** One operating system's way of answering. Called from one thread at a time. */
public interface Backend {
    void inventory(Hardware hw);

    void poll(Hardware hw, Live live);
}
