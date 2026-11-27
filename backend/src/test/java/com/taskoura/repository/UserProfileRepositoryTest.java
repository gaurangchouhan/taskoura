package com.taskoura.repository;

import com.taskoura.dto.UserAvatarProjection;
import com.taskoura.entity.User;
import com.taskoura.entity.UserProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class UserProfileRepositoryTest {

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private UserProfileRepository userProfileRepository;

    private User userWithAvatar;
    private User userWithoutProfile;

    @BeforeEach
    void setUp() {
        userWithAvatar = User.builder()
                .name("Avatar User")
                .email("avatar-test@example.com")
                .passwordHash("hash")
                .verified(true)
                .build();
        userWithAvatar = entityManager.persistAndFlush(userWithAvatar);

        UserProfile profile = UserProfile.builder()
                .userId(userWithAvatar.getId())
                .user(userWithAvatar)
                .avatarUrl("https://example.com/avatar1.png")
                .prefDocumentAccessRequests(true)
                .build();
        entityManager.persistAndFlush(profile);

        userWithoutProfile = User.builder()
                .name("No Profile User")
                .email("noprofile-test@example.com")
                .passwordHash("hash")
                .verified(true)
                .build();
        userWithoutProfile = entityManager.persistAndFlush(userWithoutProfile);
    }

    @Test
    @DisplayName("findAvatarsByUserIds: selects only projection fields and resolves avatar correctly")
    void findAvatarsByUserIds_returnsProjection() {
        List<UserAvatarProjection> projections = userProfileRepository.findAvatarsByUserIds(
                List.of(userWithAvatar.getId(), userWithoutProfile.getId())
        );

        assertThat(projections).hasSize(1);
        UserAvatarProjection proj = projections.get(0);
        assertThat(proj.getUserId()).isEqualTo(userWithAvatar.getId());
        assertThat(proj.getAvatarUrl()).isEqualTo("https://example.com/avatar1.png");
    }

    @Test
    @DisplayName("findAvatarsByUserIds: handles empty input list safely without error")
    void findAvatarsByUserIds_emptyInput() {
        List<UserAvatarProjection> projections = userProfileRepository.findAvatarsByUserIds(Collections.emptyList());
        assertThat(projections).isEmpty();
    }

    @Test
    @DisplayName("findAvatarUrlByUserId: returns avatar when profile exists")
    void findAvatarUrlByUserId_found() {
        Optional<String> avatar = userProfileRepository.findAvatarUrlByUserId(userWithAvatar.getId());
        assertThat(avatar).isPresent().contains("https://example.com/avatar1.png");
    }

    @Test
    @DisplayName("findAvatarUrlByUserId: returns empty when profile does not exist")
    void findAvatarUrlByUserId_notFound() {
        Optional<String> avatar = userProfileRepository.findAvatarUrlByUserId(userWithoutProfile.getId());
        assertThat(avatar).isEmpty();
    }
}
