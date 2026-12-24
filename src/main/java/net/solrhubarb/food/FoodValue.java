package net.solrhubarb.food;

import java.util.List;

/** Final complexity of one food plus how it was reached (for /rhubarb explain and the dump). */
public record FoodValue(float value, double raw, double base, double flatBonus, double multiplier,
                        ComplexityCalculator.Raw parts, List<String> bonusNotes, String override) {
}
