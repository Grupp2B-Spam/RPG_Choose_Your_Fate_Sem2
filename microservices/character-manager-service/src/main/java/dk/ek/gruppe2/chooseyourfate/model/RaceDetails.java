package dk.ek.gruppe2.chooseyourfate.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@Entity
@Table(name = "race_details")
public class RaceDetails {

    @Id
    private Integer id;

    @Nullable
    private String name;

    @OneToMany(mappedBy = "raceDetails")
    private List<CharacterAvatar> characters = new ArrayList<>();

    @Column(name = "starting_chapter_id", nullable = false)
    private Integer startingChapter;

    @Nullable
    @Column(name = "starting_scene_id")
    private Integer startingScene;

    @Column(name = "race_version", nullable = false)
    private Integer raceVersion = 0;

    public RaceDetails() {}
}