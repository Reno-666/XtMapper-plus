package xtr.keymapper.server.pid

class PidProvider(private val baseId: Int = 0) {
    private val pidList = HashMap<String, Int>()
    private var nextId = baseId

    @Synchronized
    fun getPid(keycode: String): Int = pidList.getOrPut(keycode) {
        if (nextId < baseId || nextId >= MAX_DYNAMIC_ID) {
            nextId = baseId
        }
        while (pidList.containsValue(nextId)) {
            nextId++
            if (nextId >= MAX_DYNAMIC_ID) {
                nextId = baseId
            }
        }
        nextId++
    }

    @Synchronized
    fun releasePidFor(keycode: String) {
        pidList.remove(keycode)
    }

    companion object {
        // Separated from keyboard indices (0..35), mouse pointers (36..38), and dpads (39..41)
        const val DYNAMIC_BASE_ID = 100
        private const val MAX_DYNAMIC_ID = 1_000_000_000
    }
}
