package com.fxstudio.app.state

/**
 * DJ performance effects (ids = native fx::PerfFx). MOTION effects change how the deck reads the
 * track (brakes, spins, rewinds, pitch); OUT effects stop the deck and leave an echo / reverb tail;
 * POST effects process the deck (gate, sweeps, filter drop, noise riser, vinyl noise).
 */
object DjPerf {
    enum class Kind { ONE_SHOT, HOLD, TOGGLE }
    enum class Family(val label: String) { BRAKE("BRAKE"), SPIN("SPIN"), PITCH("PITCH"), OUT("ECHO OUT"), FILTER("FILTRO"), TEXTURE("TEXTURA") }
    data class Def(val id: Int, val name: String, val short: String, val family: Family, val kind: Kind, val help: String)

    const val GATE_8 = 21

    val ALL: List<Def> = listOf(
        Def(0, "Vinyl Brake", "BRAKE", Family.BRAKE, Kind.ONE_SHOT, "Para como um disco em 1 tempo"),
        Def(1, "Quick Brake", "Q.BRAKE", Family.BRAKE, Kind.ONE_SHOT, "Parada rápida (1/4 de tempo)"),
        Def(2, "Slow Brake", "SLOW BRK", Family.BRAKE, Kind.ONE_SHOT, "Parada gradual em 4 tempos"),
        Def(3, "Brake Hold", "BRK HOLD", Family.BRAKE, Kind.HOLD, "Segure: para e sustenta; solte: volta no tempo"),
        Def(4, "Brake Echo", "BRK ECHO", Family.BRAKE, Kind.ONE_SHOT, "Desacelera com eco"),
        Def(5, "Turntable Stop", "TT STOP", Family.BRAKE, Kind.ONE_SHOT, "Desligar o prato"),
        Def(6, "Start / Stop", "STRT/STP", Family.BRAKE, Kind.ONE_SHOT, "Tocando: desliga o motor; parado: partida"),
        Def(7, "Backspin", "BACKSPIN", Family.SPIN, Kind.ONE_SHOT, "Puxa o disco para trás e volta no tempo"),
        Def(8, "Spinback", "SPINBACK", Family.SPIN, Kind.ONE_SHOT, "Gira para trás e para, com reverb"),
        Def(9, "Spinback Echo", "SPIN ECO", Family.SPIN, Kind.ONE_SHOT, "Spinback com eco"),
        Def(10, "Reverse Spin", "REV SPIN", Family.SPIN, Kind.ONE_SHOT, "Toca ao contrário desacelerando"),
        Def(11, "Rewind", "REWIND", Family.SPIN, Kind.ONE_SHOT, "Volta rápido e recomeça no compasso"),
        Def(12, "Tape Rewind", "TAPE RWD", Family.SPIN, Kind.ONE_SHOT, "Rebobinar fita"),
        Def(13, "Scratch Rewind", "SCR RWD", Family.SPIN, Kind.ONE_SHOT, "Scratch e rewind"),
        Def(14, "Pitch Drop", "P.DROP", Family.PITCH, Kind.HOLD, "Segure: cai uma oitava; solte: volta no tempo"),
        Def(15, "Pitch Rise", "P.RISE", Family.PITCH, Kind.HOLD, "Segure: sobe até o dobro; solte: volta no tempo"),
        Def(16, "Scratch", "SCRATCH", Family.PITCH, Kind.HOLD, "Segure: scratch no tempo; solte: volta no tempo"),
        Def(17, "Echo Out", "ECHO OUT", Family.OUT, Kind.ONE_SHOT, "Para o deck e deixa o eco (3/4 de tempo)"),
        Def(18, "Delay Out", "DLY OUT", Family.OUT, Kind.ONE_SHOT, "Para o deck com ping-pong de 1/4"),
        Def(19, "Spiral Echo", "SPIRAL", Family.OUT, Kind.ONE_SHOT, "Para o deck; ecos acelerando e subindo"),
        Def(20, "Reverb Out", "REV OUT", Family.OUT, Kind.ONE_SHOT, "Para o deck e deixa o reverb"),
        Def(21, "Gate 1/8", "GATE 1/8", Family.FILTER, Kind.HOLD, "Corta o som em colcheias na grade"),
        Def(22, "Gate 1/16", "GATE16", Family.FILTER, Kind.HOLD, "Transform em semicolcheias na grade"),
        Def(23, "Sweep Up", "SWP UP", Family.FILTER, Kind.HOLD, "Passa-altas subindo em 4 tempos"),
        Def(24, "Sweep Down", "SWP DOWN", Family.FILTER, Kind.HOLD, "Passa-baixas descendo em 4 tempos"),
        Def(25, "Filter Drop", "F.DROP", Family.FILTER, Kind.HOLD, "Fecha o filtro em 1/2 tempo"),
        Def(26, "Noise Sweep", "NOISE", Family.TEXTURE, Kind.ONE_SHOT, "Riser de ruído de 4 tempos por cima"),
        Def(27, "Vinyl Noise", "VINYL", Family.TEXTURE, Kind.TOGGLE, "Chiado e estalos de vinil"),
    )

    fun def(id: Int): Def? = ALL.getOrNull(id)

    /** 16 pads per deck (SHIFT = 9–16), chosen for transitions in funk sets. */
    val DEFAULT_PADS: List<Int> = listOf(0, 7, 8, 17, 3, 11, 22, 25, 1, 2, 5, 6, 9, 18, 19, 14)
}
