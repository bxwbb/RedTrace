package io.github.bxwbb.simulate;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 一个记分板团队：保存设置和成员持有者键（UUID、玩家名或其他记分板持有者）。 */
public final class Team {
    public static final String DEFAULT_COLOR = "reset";
    public static final String DEFAULT_VISIBILITY = "always";
    public static final String DEFAULT_COLLISION_RULE = "always";
    public static final Set<String> COLORS = Set.of(
            "reset", "black", "dark_blue", "dark_green", "dark_aqua", "dark_red",
            "dark_purple", "gold", "gray", "dark_gray", "blue", "green", "aqua",
            "red", "light_purple", "yellow", "white");
    public static final Set<String> VISIBILITIES = Set.of(
            "always", "never", "hideForOtherTeams", "hideForOwnTeam");
    public static final Set<String> COLLISION_RULES = Set.of(
            "always", "never", "pushOtherTeams", "pushOwnTeam");

    private final String name;
    private String displayName;
    private String color = DEFAULT_COLOR;
    private boolean friendlyFire = true;
    private boolean seeFriendlyInvisibles = true;
    private String nametagVisibility = DEFAULT_VISIBILITY;
    private String deathMessageVisibility = DEFAULT_VISIBILITY;
    private String collisionRule = DEFAULT_COLLISION_RULE;
    private String prefix = "";
    private String suffix = "";
    private final LinkedHashSet<String> members = new LinkedHashSet<>();

    public Team(String name) {
        this(name, name);
    }

    public Team(String name, String displayName) {
        if (!isValidName(name)) {
            throw new IllegalArgumentException(
                    "团队名称只能包含 -、+、.、_、A-Z、a-z、0-9：" + name);
        }
        this.name = name;
        this.displayName = displayName == null ? name : displayName;
    }

    public static boolean isValidName(String name) {
        return name != null && name.matches("[-+._A-Za-z0-9]+");
    }

    public String name() {
        return name;
    }

    public String displayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = Objects.requireNonNull(displayName, "displayName");
    }

    public String color() {
        return color;
    }

    public void setColor(String color) {
        if (!COLORS.contains(color)) {
            throw new IllegalArgumentException("无效的团队颜色：" + color);
        }
        this.color = color;
    }

    public boolean friendlyFire() {
        return friendlyFire;
    }

    public void setFriendlyFire(boolean friendlyFire) {
        this.friendlyFire = friendlyFire;
    }

    public boolean seeFriendlyInvisibles() {
        return seeFriendlyInvisibles;
    }

    public void setSeeFriendlyInvisibles(boolean seeFriendlyInvisibles) {
        this.seeFriendlyInvisibles = seeFriendlyInvisibles;
    }

    public String nametagVisibility() {
        return nametagVisibility;
    }

    public void setNametagVisibility(String nametagVisibility) {
        if (!VISIBILITIES.contains(nametagVisibility)) {
            throw new IllegalArgumentException("无效的团队名牌可见性：" + nametagVisibility);
        }
        this.nametagVisibility = nametagVisibility;
    }

    public String deathMessageVisibility() {
        return deathMessageVisibility;
    }

    public void setDeathMessageVisibility(String deathMessageVisibility) {
        if (!VISIBILITIES.contains(deathMessageVisibility)) {
            throw new IllegalArgumentException("无效的团队死亡消息可见性：" + deathMessageVisibility);
        }
        this.deathMessageVisibility = deathMessageVisibility;
    }

    public String collisionRule() {
        return collisionRule;
    }

    public void setCollisionRule(String collisionRule) {
        if (!COLLISION_RULES.contains(collisionRule)) {
            throw new IllegalArgumentException("无效的团队碰撞规则：" + collisionRule);
        }
        this.collisionRule = collisionRule;
    }

    public String prefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        this.prefix = Objects.requireNonNull(prefix, "prefix");
    }

    public String suffix() {
        return suffix;
    }

    public void setSuffix(String suffix) {
        this.suffix = Objects.requireNonNull(suffix, "suffix");
    }

    public List<String> members() {
        return List.copyOf(members);
    }

    public int memberCount() {
        return members.size();
    }

    public boolean containsMember(String member) {
        return members.contains(member);
    }

    void addMember(String member) {
        members.add(Objects.requireNonNull(member, "member"));
    }

    boolean removeMember(String member) {
        return members.remove(member);
    }

    int clearMembers() {
        int count = members.size();
        members.clear();
        return count;
    }

    void removeMembers(java.util.Collection<String> holders) {
        members.removeAll(holders);
    }

    public Team copy() {
        Team copy = new Team(name, displayName);
        copy.color = color;
        copy.friendlyFire = friendlyFire;
        copy.seeFriendlyInvisibles = seeFriendlyInvisibles;
        copy.nametagVisibility = nametagVisibility;
        copy.deathMessageVisibility = deathMessageVisibility;
        copy.collisionRule = collisionRule;
        copy.prefix = prefix;
        copy.suffix = suffix;
        copy.members.addAll(members);
        return copy;
    }
}
