extern void CabooseQueueProbeStart(void);

__attribute__((constructor)) static void CabooseQueueProbeLaunch(void) {
    CabooseQueueProbeStart();
}
