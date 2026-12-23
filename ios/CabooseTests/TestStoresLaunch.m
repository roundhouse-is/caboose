extern void CabooseTestStoresPrepare(void);

__attribute__((constructor)) static void CabooseTestStoresLaunch(void) {
    CabooseTestStoresPrepare();
}
