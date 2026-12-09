package bg.krasimira.reader

// Token constants from rany2/edge-tts (LGPL 3.0).
internal object EdgeDigestConstants {
    val sha256_initial = intArrayOf(
        0x6a09e667u.toInt(), 0xbb67ae85u.toInt(), 0x3c6ef372u.toInt(), 0xa54ff53au.toInt(), 0x510e527fu.toInt(), 0x9b05688cu.toInt(),
        0x1f83d9abu.toInt(), 0x5be0cd19u.toInt(),
    )
    val sha256_state = intArrayOf(
        0xfd9fbea2u.toInt(), 0x91243ce7u.toInt(), 0xbe499094u.toInt(), 0xcd2e1e0au.toInt(), 0x6c006f49u.toInt(), 0x04bd35abu.toInt(),
        0xfeb0a7e4u.toInt(), 0x03effbd2u.toInt(),
    )
    val sha256_schedule = intArrayOf(
        0xeb24bf9eu.toInt(), 0x1558691fu.toInt(), 0xa0c09ee2u.toInt(), 0x0cfa32bau.toInt(), 0xa622ee8cu.toInt(), 0xd1dd9491u.toInt(),
        0xc0dd25a0u.toInt(), 0xf9e70ab6u.toInt(), 0xf0c31573u.toInt(), 0x7058ce4eu.toInt(), 0x7188e606u.toInt(), 0x00e5ab33u.toInt(),
        0xd258b060u.toInt(), 0x72766564u.toInt(),
    )
    val sha256_round_constants = intArrayOf(
        0x428a2f98u.toInt(), 0x71374491u.toInt(), 0xb5c0fbcfu.toInt(), 0xe9b5dba5u.toInt(), 0x3956c25bu.toInt(), 0x59f111f1u.toInt(),
        0x923f82a4u.toInt(), 0xab1c5ed5u.toInt(), 0xd807aa98u.toInt(), 0x12835b01u.toInt(), 0x243185beu.toInt(), 0x550c7dc3u.toInt(),
        0x72be5d74u.toInt(), 0x80deb1feu.toInt(), 0x9bdc06a7u.toInt(), 0xc19bf174u.toInt(), 0xe49b69c1u.toInt(), 0xefbe4786u.toInt(),
        0x0fc19dc6u.toInt(), 0x240ca1ccu.toInt(), 0x2de92c6fu.toInt(), 0x4a7484aau.toInt(), 0x5cb0a9dcu.toInt(), 0x76f988dau.toInt(),
        0x983e5152u.toInt(), 0xa831c66du.toInt(), 0xb00327c8u.toInt(), 0xbf597fc7u.toInt(), 0xc6e00bf3u.toInt(), 0xd5a79147u.toInt(),
        0x06ca6351u.toInt(), 0x14292967u.toInt(), 0x27b70a85u.toInt(), 0x2e1b2138u.toInt(), 0x4d2c6dfcu.toInt(), 0x53380d13u.toInt(),
        0x650a7354u.toInt(), 0x766a0abbu.toInt(), 0x81c2c92eu.toInt(), 0x92722c85u.toInt(), 0xa2bfe8a1u.toInt(), 0xa81a664bu.toInt(),
        0xc24b8b70u.toInt(), 0xc76c51a3u.toInt(), 0xd192e819u.toInt(), 0xd6990624u.toInt(), 0xf40e3585u.toInt(), 0x106aa070u.toInt(),
        0x19a4c116u.toInt(), 0x1e376c08u.toInt(), 0x2748774cu.toInt(), 0x34b0bcb5u.toInt(), 0x391c0cb3u.toInt(), 0x4ed8aa4au.toInt(),
        0x5b9cca4fu.toInt(), 0x682e6ff3u.toInt(), 0x748f82eeu.toInt(), 0x78a5636fu.toInt(), 0x84c87814u.toInt(), 0x8cc70208u.toInt(),
        0x90befffau.toInt(), 0xa4506cebu.toInt(), 0xbef9a3f7u.toInt(), 0xc67178f2u.toInt(),
    )
    val cs64_coefficients = intArrayOf(
        0xe82e91b1u.toInt(), 0xb32700d0u.toInt(), 0x44de24c6u.toInt(), 0x88dff51du.toInt(), 0x3beb65bcu.toInt(), 0x29514038u.toInt(),
        0xc89c5933u.toInt(), 0xb328cbdfu.toInt(), 0x8d1ec211u.toInt(), 0xd405b4d5u.toInt(), 0x314ef5d5u.toInt(), 0x26e55f3cu.toInt(),
        0xe92491b1u.toInt(), 0x607801c6u.toInt(), 0xf0a5b9d5u.toInt(), 0x82b2c1fbu.toInt(), 0x06064cf3u.toInt(), 0xfa51a3dau.toInt(),
        0xda79fa60u.toInt(), 0x207cc464u.toInt(), 0xbed20560u.toInt(), 0x3c3c74f3u.toInt(), 0x89f9c9f8u.toInt(), 0xd2d14b61u.toInt(),
        0x35fa38c6u.toInt(), 0xbb04a2c1u.toInt(), 0xcb49e3c6u.toInt(), 0xc5626167u.toInt(),
    )
}
