package dk.ek.gruppe2.chooseyourfate.controller;

import dk.ek.gruppe2.chooseyourfate.dto.CharacterResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.CharacterViewResponseDTO;
import dk.ek.gruppe2.chooseyourfate.dto.CreateCharacterRequestDTO;
import dk.ek.gruppe2.chooseyourfate.dto.MultipleCharacterViewsResponseDto;
import dk.ek.gruppe2.chooseyourfate.security.GatewayIdentity;
import dk.ek.gruppe2.chooseyourfate.service.CharacterService;

import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;


import java.util.List;
import java.util.Map;

@RestController
@RequestMapping(value = "/choose-your-fate/characters", version = "1")
public class CharacterController {
    private final CharacterService characterService;

    public CharacterController(CharacterService characterService) {
        this.characterService = characterService;
    }

    @GetMapping
    public List<CharacterResponseDTO> getAllCharacters(
    ) {
        return characterService.getAllCharacters();
    }

    @GetMapping("/{id}")
    public CharacterResponseDTO getCharacterById(
            @PathVariable Integer id
    ) {
        
        return characterService.getCharacterById(id);
    }

    // Returns the character screen view with character, chapter, race, stats, and creation-limit info together.
    @GetMapping("/all/view")
    public MultipleCharacterViewsResponseDto getOwnedCharacterViews() {
        return characterService.getOwnedCharacterViews();
    }

    @PostMapping
    public CharacterResponseDTO createCharacter(
            @Valid @RequestBody CreateCharacterRequestDTO request) {

        return characterService.createCharacter(request);
    }

    @DeleteMapping("/{id}")
    public void deleteCharacter(@PathVariable Integer id) {
        characterService.deleteCharacter(id);
    }

    @GetMapping("/all")
    public List<CharacterResponseDTO> getOwnedCharacters() {
        return characterService.getOwnedCharacters();
    }

    @GetMapping("/identity")
    public Map<String, Object> getIdentity(
            JwtAuthenticationToken authentication) {

        return Map.of(
                "subject", GatewayIdentity.subject(),
                "issuer", authentication.getToken().getIssuer().toString(),
                "authorities", authentication.getAuthorities()
        );
    }
}