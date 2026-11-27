package com.taskoura.service;

import com.taskoura.dto.ProjectMemberDtos.InviteMemberRequest;
import com.taskoura.dto.ProjectMemberDtos.ProjectMemberResponse;
import com.taskoura.dto.ProjectMemberDtos.UpdateRoleRequest;
import com.taskoura.dto.UserAvatarProjection;
import com.taskoura.entity.Project;
import com.taskoura.entity.ProjectMember;
import com.taskoura.entity.User;
import com.taskoura.exception.ConflictException;
import com.taskoura.exception.NotFoundException;
import com.taskoura.repository.ProjectMemberRepository;
import com.taskoura.repository.UserProfileRepository;
import com.taskoura.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProjectMemberServiceTest {

    @Mock
    private ProjectMemberRepository projectMemberRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ProjectService projectService;

    @Mock
    private NotificationService notificationService;

    @Mock
    private EmailService emailService;

    @Mock
    private UserProfileRepository userProfileRepository;

    @InjectMocks
    private ProjectMemberService projectMemberService;

    private UUID projectId;
    private Project sampleProject;
    private User sampleUser;

    @BeforeEach
    void setUp() {
        projectId = UUID.randomUUID();
        sampleProject = Project.builder().id(projectId).name("Sample Project").build();
        sampleUser = User.builder().id(UUID.randomUUID()).name("Jane Doe").email("jane@example.com").build();
    }

    @Test
    @DisplayName("inviteMember: successfully invites registered user with specified role")
    void inviteMember_success() {
        InviteMemberRequest request = new InviteMemberRequest("jane@example.com", "Member");
        ProjectMember savedMember = ProjectMember.builder()
                .id(UUID.randomUUID())
                .project(sampleProject)
                .user(sampleUser)
                .role("Member")
                .build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(userRepository.findByEmailIgnoreCase("jane@example.com")).thenReturn(Optional.of(sampleUser));
        when(projectMemberRepository.existsByProjectIdAndUserId(projectId, sampleUser.getId())).thenReturn(false);
        when(projectMemberRepository.save(any(ProjectMember.class))).thenReturn(savedMember);
        when(userProfileRepository.findAvatarUrlByUserId(sampleUser.getId()))
                .thenReturn(Optional.of("https://example.com/avatar.png"));

        ProjectMemberResponse response = projectMemberService.inviteMember(projectId, request);

        assertThat(response).isNotNull();
        assertThat(response.userEmail()).isEqualTo("jane@example.com");
        assertThat(response.userName()).isEqualTo("Jane Doe");
        assertThat(response.role()).isEqualTo("Member");
        assertThat(response.avatarUrl()).isEqualTo("https://example.com/avatar.png");
        verify(projectMemberRepository).save(any(ProjectMember.class));
        verify(projectMemberRepository).flush();
    }

    @Test
    @DisplayName("inviteMember: throws NotFoundException when email is not registered")
    void inviteMember_userNotFound_throwsNotFound() {
        InviteMemberRequest request = new InviteMemberRequest("nonexistent@example.com", "Member");

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(userRepository.findByEmailIgnoreCase("nonexistent@example.com")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("nonexistent@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectMemberService.inviteMember(projectId, request))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("No user found with this email");

        verify(projectMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("inviteMember: throws ConflictException when user is already a member")
    void inviteMember_alreadyMember_throwsConflict() {
        InviteMemberRequest request = new InviteMemberRequest("jane@example.com", "Member");

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(userRepository.findByEmailIgnoreCase("jane@example.com")).thenReturn(Optional.of(sampleUser));
        when(projectMemberRepository.existsByProjectIdAndUserId(projectId, sampleUser.getId())).thenReturn(true);

        assertThatThrownBy(() -> projectMemberService.inviteMember(projectId, request))
                .isInstanceOf(ConflictException.class)
                .hasMessage("User is already a member of this project");

        verify(projectMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("inviteMember: succeeds even when email service throws")
    void inviteMember_emailServiceThrows_stillSucceeds() {
        InviteMemberRequest request = new InviteMemberRequest("jane@example.com", "Member");
        ProjectMember savedMember = ProjectMember.builder()
                .id(UUID.randomUUID())
                .project(sampleProject)
                .user(sampleUser)
                .role("Member")
                .build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(userRepository.findByEmailIgnoreCase("jane@example.com")).thenReturn(Optional.of(sampleUser));
        when(projectMemberRepository.existsByProjectIdAndUserId(projectId, sampleUser.getId())).thenReturn(false);
        when(projectMemberRepository.save(any(ProjectMember.class))).thenReturn(savedMember);
        when(userProfileRepository.findAvatarUrlByUserId(sampleUser.getId())).thenReturn(Optional.empty());
        doThrow(new RuntimeException("SMTP connect failed")).when(emailService).sendProjectInviteEmail(any(), any(), any(), any(), any());

        ProjectMemberResponse response = projectMemberService.inviteMember(projectId, request);

        assertThat(response).isNotNull();
        assertThat(response.userEmail()).isEqualTo("jane@example.com");
        verify(projectMemberRepository).save(any(ProjectMember.class));
    }

    @Test
    @DisplayName("getMembers: synthesizes owner in memory with zero database writes when row is absent")
    void getMembers_ownerAlwaysPresentWhenNoMemberRow() {
        User owner = User.builder().id(UUID.randomUUID()).name("Owner User").email("owner@example.com").build();
        Project projectWithOwner = Project.builder().id(projectId).name("Sample Project").owner(owner).build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(projectWithOwner);
        when(projectMemberRepository.findByProjectId(projectId)).thenReturn(new ArrayList<>());
        when(userProfileRepository.findAvatarsByUserIds(anyCollection())).thenReturn(Collections.emptyList());

        List<ProjectMemberResponse> responses = projectMemberService.getMembers(projectId);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).role()).isEqualTo("Owner");
        assertThat(responses.get(0).userEmail()).isEqualTo("owner@example.com");
        assertThat(responses.get(0).userName()).isEqualTo("Owner User");
        assertThat(responses.get(0).id()).isNull(); // In-memory synthesized representation
        // Strictly read-only: no writes performed!
        verify(projectMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("getMembers: owner appears exactly once when already present in project_members")
    void getMembers_ownerAlreadyPresent_appearsExactlyOnce() {
        User owner = User.builder().id(UUID.randomUUID()).name("Owner User").email("owner@example.com").build();
        Project projectWithOwner = Project.builder().id(projectId).name("Sample Project").owner(owner).build();
        ProjectMember ownerMember = ProjectMember.builder()
                .id(UUID.randomUUID())
                .project(projectWithOwner)
                .user(owner)
                .role("Owner")
                .build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(projectWithOwner);
        when(projectMemberRepository.findByProjectId(projectId)).thenReturn(List.of(ownerMember));
        when(userProfileRepository.findAvatarsByUserIds(anyCollection())).thenReturn(Collections.emptyList());

        List<ProjectMemberResponse> responses = projectMemberService.getMembers(projectId);

        // Exactly once — not duplicated!
        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).role()).isEqualTo("Owner");
        assertThat(responses.get(0).userId()).isEqualTo(owner.getId());
        verify(projectMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("getMembers: batch avatar projection resolves avatars correctly")
    void getMembers_batchAvatarProjection_resolvesAvatars() {
        UUID ownerId = UUID.randomUUID();
        User owner = User.builder().id(ownerId).name("Owner User").email("owner@example.com").build();
        Project projectWithOwner = Project.builder().id(projectId).name("Sample Project").owner(owner).build();
        ProjectMember ownerMember = ProjectMember.builder()
                .id(UUID.randomUUID())
                .project(projectWithOwner)
                .user(owner)
                .role("Owner")
                .build();

        UserAvatarProjection mockProjection = mock(UserAvatarProjection.class);
        when(mockProjection.getUserId()).thenReturn(ownerId);
        when(mockProjection.getAvatarUrl()).thenReturn("https://example.com/owner-avatar.png");

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(projectWithOwner);
        when(projectMemberRepository.findByProjectId(projectId)).thenReturn(List.of(ownerMember));
        when(userProfileRepository.findAvatarsByUserIds(anyCollection())).thenReturn(List.of(mockProjection));

        List<ProjectMemberResponse> responses = projectMemberService.getMembers(projectId);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).avatarUrl()).isEqualTo("https://example.com/owner-avatar.png");
    }

    @Test
    @DisplayName("updateRole: updates role and returns updated response with projection avatar")
    void updateRole_success() {
        UUID userId = sampleUser.getId();
        UpdateRoleRequest request = new UpdateRoleRequest("Owner");
        ProjectMember member = ProjectMember.builder()
                .id(UUID.randomUUID())
                .project(sampleProject)
                .user(sampleUser)
                .role("Member")
                .build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(projectMemberRepository.findByProjectIdAndUserId(projectId, userId)).thenReturn(Optional.of(member));
        when(projectMemberRepository.save(any(ProjectMember.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(userProfileRepository.findAvatarUrlByUserId(userId)).thenReturn(Optional.of("https://example.com/jane.png"));

        ProjectMemberResponse response = projectMemberService.updateRole(projectId, userId, request);

        assertThat(response.role()).isEqualTo("Owner");
        assertThat(response.avatarUrl()).isEqualTo("https://example.com/jane.png");
        verify(projectMemberRepository).save(member);
        verify(projectMemberRepository).flush();
    }

    @Test
    @DisplayName("updateRole: demoting the project owner throws ConflictException")
    void updateRole_ownerDemotion_throwsConflictException() {
        UUID ownerId = UUID.randomUUID();
        User owner = User.builder().id(ownerId).name("Owner").email("owner@example.com").build();
        Project projectWithOwner = Project.builder().id(projectId).name("Project").owner(owner).build();
        UpdateRoleRequest request = new UpdateRoleRequest("Member");

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(projectWithOwner);

        assertThatThrownBy(() -> projectMemberService.updateRole(projectId, ownerId, request))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Cannot demote the project owner");
    }

    @Test
    @DisplayName("updateRole: synthesized legacy owner updating to Owner returns controlled response")
    void updateRole_synthesizedOwner_returnsControlledResponse() {
        UUID ownerId = UUID.randomUUID();
        User owner = User.builder().id(ownerId).name("Owner").email("owner@example.com").build();
        Project projectWithOwner = Project.builder().id(projectId).name("Project").owner(owner).build();
        UpdateRoleRequest request = new UpdateRoleRequest("Owner");

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(projectWithOwner);
        when(projectMemberRepository.findByProjectIdAndUserId(projectId, ownerId)).thenReturn(Optional.empty());
        when(userProfileRepository.findAvatarUrlByUserId(ownerId)).thenReturn(Optional.of("https://example.com/avatar.png"));

        ProjectMemberResponse response = projectMemberService.updateRole(projectId, ownerId, request);

        assertThat(response.role()).isEqualTo("Owner");
        assertThat(response.userId()).isEqualTo(ownerId);
        assertThat(response.avatarUrl()).isEqualTo("https://example.com/avatar.png");
        verify(projectMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateRole: throws NotFoundException when membership does not exist")
    void updateRole_notFound() {
        UUID userId = UUID.randomUUID();
        UpdateRoleRequest request = new UpdateRoleRequest("Owner");

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(projectMemberRepository.findByProjectIdAndUserId(projectId, userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectMemberService.updateRole(projectId, userId, request))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Membership not found");
    }

    @Test
    @DisplayName("removeMember: deletes member from repository")
    void removeMember_success() {
        UUID userId = sampleUser.getId();
        ProjectMember member = ProjectMember.builder()
                .id(UUID.randomUUID())
                .project(sampleProject)
                .user(sampleUser)
                .role("Member")
                .build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(projectMemberRepository.findByProjectIdAndUserId(projectId, userId)).thenReturn(Optional.of(member));

        projectMemberService.removeMember(projectId, userId);

        verify(projectMemberRepository).delete(member);
        verify(projectMemberRepository).flush();
    }

    @Test
    @DisplayName("removeMember: removing the project owner throws ConflictException")
    void removeMember_owner_throwsConflictException() {
        UUID ownerId = UUID.randomUUID();
        User owner = User.builder().id(ownerId).name("Owner").email("owner@example.com").build();
        Project projectWithOwner = Project.builder().id(projectId).name("Project").owner(owner).build();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(projectWithOwner);

        assertThatThrownBy(() -> projectMemberService.removeMember(projectId, ownerId))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Cannot remove the project owner");
        verify(projectMemberRepository, never()).delete(any());
    }

    @Test
    @DisplayName("removeMember: throws NotFoundException when membership does not exist")
    void removeMember_notFound() {
        UUID userId = UUID.randomUUID();

        when(projectService.getProjectEntityOrThrow(projectId)).thenReturn(sampleProject);
        when(projectMemberRepository.findByProjectIdAndUserId(projectId, userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectMemberService.removeMember(projectId, userId))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("Membership not found");
    }
}
