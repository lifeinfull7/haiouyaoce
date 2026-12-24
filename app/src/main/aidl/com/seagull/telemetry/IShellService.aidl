package com.seagull.telemetry;

interface IShellService {
    void destroy() = 16777114;
    String exec(in String[] command) = 1;
}
