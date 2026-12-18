package dev.yachiyoc.combat;

/**
 * 自动切换武器的时机。
 */
public enum WeaponSwitchMode {
    /** 静默切换：本地手持不动，只给服务端发「换到武器 → 攻击 → 换回来」，命中带武器附魔。 */
    SILENT,
    /** 每次攻击切到武器并保持（原来默认的行为）。 */
    PER_ATTACK,
    /** 有目标时保持手持武器，失去目标后切回原来的快捷栏格。 */
    SWAP_BACK
}
