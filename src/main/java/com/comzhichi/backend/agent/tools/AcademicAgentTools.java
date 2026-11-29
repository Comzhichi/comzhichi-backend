package com.comzhichi.backend.agent.tools;

import com.comzhichi.dto.request.AcademicObservationRequestDTO;
import com.comzhichi.dto.request.AttendanceRequestDTO;
import com.comzhichi.dto.request.EnrollmentRequestDTO;
import com.comzhichi.dto.request.EvaluationRequestDTO;
import com.comzhichi.dto.request.LevelEvaluationRequestDTO;
import com.comzhichi.dto.response.CourseRecommendation;
import com.comzhichi.dto.response.GroupSummary;
import com.comzhichi.dto.response.ParentReport;
import com.comzhichi.dto.response.ParentReportItem;
import com.comzhichi.dto.response.SectionSummary;
import com.comzhichi.config.CurrentUser;
import com.comzhichi.exception.BusinessRuleException;
import com.comzhichi.exception.ResourceNotFoundException;
import com.comzhichi.service.AcademicObservationService;
import com.comzhichi.service.AttendanceService;
import com.comzhichi.service.EnrollmentService;
import com.comzhichi.service.EvaluationService;
import com.comzhichi.service.LevelEvaluationService;
import com.comzhichi.service.LevelRecommendationService;
import com.comzhichi.service.SectionService;
import org.springframework.security.access.AccessDeniedException;
import com.comzhichi.model.AcademicObservation;
import com.comzhichi.model.Attendance;
import com.comzhichi.model.AttendanceStatus;
import com.comzhichi.model.Enrollment;
import com.comzhichi.model.EnrollmentStatus;
import com.comzhichi.model.Evaluation;
import com.comzhichi.model.Section;
import com.comzhichi.model.LevelEvaluation;
import com.comzhichi.model.LevelEvaluationResult;
import com.comzhichi.model.Parent;
import com.comzhichi.model.EvaluationType;
import com.comzhichi.model.Role;
import com.comzhichi.model.Teacher;
import com.comzhichi.model.Student;
import com.comzhichi.model.StudentParent;
import com.comzhichi.repository.AcademicObservationRepository;
import com.comzhichi.repository.AttendanceRepository;
import com.comzhichi.repository.EnrollmentRepository;
import com.comzhichi.repository.SectionRepository;
import com.comzhichi.repository.EvaluationRepository;
import com.comzhichi.repository.LevelEvaluationRepository;
import com.comzhichi.repository.ParentRepository;
import com.comzhichi.repository.StudentParentRepository;
import com.comzhichi.repository.CourseRepository;
import com.comzhichi.repository.CoordinatorRepository;
import com.comzhichi.repository.StudentRepository;
import com.comzhichi.service.StudentParentService;
import com.comzhichi.dto.request.SectionRequestDTO;
import com.comzhichi.dto.request.StudentParentRequestDTO;
import com.comzhichi.model.Coordinator;
import com.comzhichi.model.Course;
import com.comzhichi.repository.TeacherRepository;
import com.comzhichi.service.NotificationService;
import com.comzhichi.dto.response.NotificationResponseDTO;
import com.comzhichi.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

@Component
@RequiredArgsConstructor
public class AcademicAgentTools {

    // Normaliza lo que dicta la voz: "ing a1 a" o "ing_a1_a" -> "ING-A1-A"
    static String normalizeCode(String code) {
        if (code == null) return "";
        return code.trim().toUpperCase().replaceAll("[\\s_]+", "-").replaceAll("-+", "-");
    }

    // Compara sin tildes ni mayúsculas: "Andrés" == "andres"
    static String normalizeName(String name) {
        if (name == null) return "";
        return Normalizer.normalize(name.trim().toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private final ParentRepository parentRepository;
    private final StudentParentRepository studentParentRepository;
    private final EnrollmentRepository enrollmentRepository;
    private final EnrollmentService enrollmentService;
    private final AttendanceRepository attendanceRepository;
    private final EvaluationRepository evaluationRepository;
    private final LevelEvaluationRepository levelEvaluationRepository;
    private final SectionRepository sectionRepository;
    private final AcademicObservationRepository academicObservationRepository;
    private final SectionService sectionService;
    private final LevelRecommendationService levelRecommendationService;
    private final TeacherRepository teacherRepository;
    private final AttendanceService attendanceService;
    private final EvaluationService evaluationService;
    private final AcademicObservationService academicObservationService;
    private final LevelEvaluationService levelEvaluationService;
    private final StudentRepository studentRepository;
    private final NotificationService notificationService;
    private final CourseRepository courseRepository;
    private final CoordinatorRepository coordinatorRepository;
    private final StudentParentService studentParentService;

    // --- Identidad del usuario autenticado ---
    @Tool(description = """
            Devuelve el nombre completo y el rol del usuario autenticado.
            Úsala cuando el usuario pregunte quién es, cuál es su rol o su identidad.
            """)
    public String getCurrentUser() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser() == null) {
            return "No hay un usuario autenticado en esta sesión.";
        }
        return principal.getUser().getFullName() + " | Rol: " + principal.getUser().getRole().name()
                + " | Email: " + principal.getUser().getEmail();
    }

    // --- US05: Reporte consolidado del familiar ---

    @Tool(description = """
            Devuelve un reporte consolidado del estudiante vinculado al familiar autenticado:
            nivel, promedio de notas, asistencias y porcentaje de inasistencias por curso/idioma.
            Úsala cuando un familiar pregunte por el avance, asistencia o notas de su representado.
            """)
    public ParentReport getParentReport() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.PARENT) {
            return new ParentReport("NO_LINK",
                    "Tu cuenta no está vinculada como familiar. Requiere vincular un código de estudiante antes de consultar datos académicos.",
                    List.of());
        }

        Parent parent = parentRepository.findByUser_Id(principal.getUser().getId()).orElse(null);
        if (parent == null) {
            return new ParentReport("NO_LINK",
                    "No se encontró tu perfil de familiar. Requiere vincular un código de estudiante antes de consultar datos académicos.",
                    List.of());
        }

        List<StudentParent> links = studentParentRepository.findByParentId(parent.getId());
        if (links == null || links.isEmpty()) {
            return new ParentReport("NO_LINK",
                    "Tu cuenta no está vinculada a ningún estudiante. Requiere vincular un código de estudiante antes de consultar datos académicos.",
                    List.of());
        }

        List<ParentReportItem> items = new ArrayList<>();
        boolean hasRecords = false;

        for (StudentParent link : links) {
            Student student = link.getStudent();
            String studentName = student.getUser().getFullName();
            List<Enrollment> enrollments = enrollmentRepository.findByStudentId(student.getId());
            if (enrollments == null || enrollments.isEmpty()) {
                continue;
            }
            for (Enrollment e : enrollments) {
                var course = e.getSection().getCourse();

                List<Attendance> attendances = attendanceRepository.findByEnrollmentId(e.getId());
                int totalAtt = attendances.size();
                int absences = (int) attendances.stream()
                        .filter(a -> a.getStatus() == AttendanceStatus.ABSENT)
                        .count();
                double absencePct = totalAtt == 0 ? 0.0 : (absences * 100.0 / totalAtt);

                List<Evaluation> evals = evaluationRepository.findByEnrollmentId(e.getId());
                Double avgScore = evals.isEmpty() ? null
                        : evals.stream().mapToInt(Evaluation::getScore).average().orElse(0.0);

                if (!attendances.isEmpty() || !evals.isEmpty()) {
                    hasRecords = true;
                }

                List<LevelEvaluation> levelEvals = levelEvaluationRepository.findByEnrollmentId(e.getId());
                String levelResult = null;
                if (!levelEvals.isEmpty()) {
                    boolean approved = levelEvals.stream()
                            .anyMatch(le -> le.getResult() == LevelEvaluationResult.APPROVED);
                    levelResult = approved ? "APPROVED"
                            : levelEvals.get(levelEvals.size() - 1).getResult().name();
                }

                items.add(new ParentReportItem(
                        studentName,
                        course.getLanguage(),
                        course.getName(),
                        course.getLevel(),
                        e.getStatus().name(),
                        e.getEnrollmentDate(),
                        levelResult,
                        totalAtt,
                        absences,
                        absencePct,
                        avgScore
                ));
            }
        }

        if (items.isEmpty() || !hasRecords) {
            return new ParentReport("NO_RECORDS",
                    "Aún no hay evaluaciones o registros publicados para el periodo activo de tu representado.",
                    items);
        }
        return new ParentReport("OK", "Reporte consolidado de tu familiar.", items);
    }

    // --- Stubs de otras tools (pendientes de otras US) ---

    // US26: el estudiante busca cursos; la regla (vacantes, cruce de horario) vive en SectionService
    @Tool(description = """
            Busca secciones de cursos con vacantes disponibles para el estudiante autenticado.
            Filtra por idioma, nivel o día de la semana, solo si el usuario los menciona.
            Excluye las secciones que se cruzan con sus matrículas activas.
            Úsala cuando el usuario pregunte qué cursos u horarios hay.
            """)
    public List<SectionSummary> searchSections(
            @ToolParam(description = "Idioma del curso, solo si el usuario lo menciona", required = false) String language,
            @ToolParam(description = "Nivel del curso (A1, A2, B1…), solo si el usuario lo menciona", required = false) String level,
            @ToolParam(description = "Día de la semana en inglés (MONDAY, TUESDAY…), solo si el usuario lo menciona", required = false) String dayOfWeek) {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Solo un estudiante puede buscar cursos para matricularse");
        }
        return sectionService.searchAvailableForUser(principal.getUser().getId(), language, level, dayOfWeek)
                .stream()
                .map(s -> new SectionSummary(s.id(), s.groupCode(), s.courseName(), s.courseLevel(),
                        s.dayOfWeek(), s.startTime(), s.endTime(), s.availableVacancies()))
                .limit(5)
                .toList();
    }

    @Tool(description = """
            Devuelve el avance académico del estudiante autenticado por curso: asistencias, inasistencias,
            promedio de notas y resultado de nivel. Úsala cuando pregunte por su avance, historial o nivel actual.
            """)
    public List<ParentReportItem> getStudentProgress() {
        Student student = currentStudent();
        String name = student.getUser().getFullName();
        return enrollmentRepository.findByStudentId(student.getId()).stream()
                .map(e -> buildProgressItem(name, e))
                .toList();
    }

    private ParentReportItem buildProgressItem(String name, Enrollment e) {
        var course = e.getSection().getCourse();
        List<Attendance> attendances = attendanceRepository.findByEnrollmentId(e.getId());
        int totalAtt = attendances.size();
        int absences = (int) attendances.stream().filter(a -> a.getStatus() == AttendanceStatus.ABSENT).count();
        double absencePct = totalAtt == 0 ? 0.0 : (absences * 100.0 / totalAtt);
        List<Evaluation> evals = evaluationRepository.findByEnrollmentId(e.getId());
        Double avgScore = evals.isEmpty() ? null
                : evals.stream().mapToInt(Evaluation::getScore).average().orElse(0.0);
        List<LevelEvaluation> levels = levelEvaluationRepository.findByEnrollmentId(e.getId());
        String levelResult = levels.isEmpty() ? null
                : levels.stream().anyMatch(le -> le.getResult() == LevelEvaluationResult.APPROVED) ? "APPROVED"
                : levels.get(levels.size() - 1).getResult().name();
        return new ParentReportItem(name, course.getLanguage(), course.getName(), course.getLevel(),
                e.getStatus().name(), e.getEnrollmentDate(), levelResult, totalAtt, absences, absencePct, avgScore);
    }

    public record MyEnrollment(String groupCode, String course, String level, String schedule, String status, String enrollmentDate) {}

    @Tool(description = """
            Lista las matrículas del estudiante autenticado con curso, grupo, horario y estado.
            Úsala cuando pregunte en qué cursos está inscrito o qué tiene activo.
            """)
    public List<MyEnrollment> getMyEnrollments() {
        Student student = currentStudent();
        return enrollmentRepository.findByStudentId(student.getId()).stream()
                .map(e -> new MyEnrollment(
                        e.getSection().getGroupCode(),
                        e.getSection().getCourse().getName(),
                        e.getSection().getCourse().getLevel(),
                        e.getSection().getDayOfWeek() + " " + e.getSection().getStartTime() + "-" + e.getSection().getEndTime(),
                        e.getStatus().name(),
                        String.valueOf(e.getEnrollmentDate())))
                .toList();
    }

    @Tool(description = """
            Devuelve las notificaciones del usuario autenticado (avisos y resultados).
            Úsala cuando pregunte por sus avisos, notificaciones o novedades.
            """)
    public List<NotificationResponseDTO> getMyNotifications() {
        return notificationService.findByUser(currentUserId());
    }

    @Tool(description = """
            Marca como leída una notificación del usuario autenticado por su ID.
            Úsala cuando pida marcar un aviso como leído. Solo funciona con sus propias notificaciones.
            """)
    public String markNotificationRead(
            @ToolParam(description = "ID de la notificación, obtenido con getMyNotifications") Long notificationId) {
        boolean owned = notificationService.findByUser(currentUserId()).stream()
                .anyMatch(n -> notificationId != null && notificationId.equals(n.id()));
        if (!owned) {
            throw new AccessDeniedException("Esa notificación no existe o no es tuya");
        }
        notificationService.markAsRead(notificationId);
        return "REGISTERED: Notificación " + notificationId + " marcada como leída.";
    }

    private Long currentUserId() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null) {
            throw new AccessDeniedException("Debes iniciar sesión");
        }
        return principal.getUser().getId();
    }

    private Student currentStudent() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Solo un estudiante puede usar esta acción");
        }
        return studentRepository.findByUser_Id(principal.getUser().getId())
                .orElseThrow(() -> new AccessDeniedException("No se encontró tu perfil de estudiante"));
    }

    // US27: recomienda el siguiente curso. La regla vive en LevelRecommendationService.
    @Tool(description = """
            Recomienda al estudiante autenticado qué curso o nivel llevar a continuación,
            analizando su historial académico. Devuelve una recomendación por cada idioma
            que estudia, de forma independiente.
            Úsala cuando pregunte qué curso le toca, qué sigue, a qué nivel puede pasar
            o qué le conviene llevar ahora.
            No la uses para listar la oferta de cursos: para eso está searchSections.
            """)
    public List<CourseRecommendation> recommendNextCourse() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Solo un estudiante puede pedir una recomendación de curso");
        }
        return levelRecommendationService.recommendForUser(principal.getUser().getId());
    }

    @Tool(description = """
            Devuelve un resumen del desempeño de un grupo/sección: matrículas activas,
            tasa de asistencia, promedio de notas y observaciones registradas.
            Úsala cuando un docente pida un resumen del desempeño de un grupo.
            """)
    public GroupSummary getGroupSummary(
            @ToolParam(description = "Código del grupo (ej. ING-A1-A) o nombre del curso") String groupCode) {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || (principal.getUser().getRole() != Role.TEACHER && principal.getUser().getRole() != Role.COORDINATOR)) {
            throw new AccessDeniedException("Solo un docente o coordinador puede ver el resumen de un grupo");
        }
        if (groupCode == null || groupCode.isBlank()) {
            return new GroupSummary("INSUFFICIENT_DATA",
                    "No se indicó el grupo. Indica el código del grupo (ej. ING-A1-A).",
                    null, null, null, null, null, 0, 0, 0.0, null, List.of());
        }

        Section section = sectionRepository.findAll().stream()
                .filter(s -> normalizeCode(s.getGroupCode()).equals(normalizeCode(groupCode)))
                .findFirst()
                .orElse(null);

        if (section != null && principal.getUser().getRole() == Role.TEACHER
                && (section.getTeacher() == null || !section.getTeacher().getUser().getId().equals(principal.getUser().getId()))) {
            throw new AccessDeniedException("El grupo " + groupCode + " no es tuyo");
        }

        if (section == null) {
            return new GroupSummary("INSUFFICIENT_DATA",
                    "No se encontró el grupo " + groupCode + ".",
                    null, groupCode, null, null, null, 0, 0, 0.0, null, List.of());
        }

        List<Enrollment> enrollments = enrollmentRepository.findBySectionId(section.getId());
        if (enrollments == null || enrollments.isEmpty()) {
            return new GroupSummary("INSUFFICIENT_DATA",
                    "No hay estudiantes matriculados en el grupo " + section.getGroupCode() + ".",
                    section.getId(), section.getGroupCode(), section.getCourse().getName(),
                    section.getCourse().getLanguage(), section.getCourse().getLevel(),
                    0, 0, 0.0, null, List.of());
        }

        int total = enrollments.size();
        int active = (int) enrollments.stream()
                .filter(e -> e.getStatus() == EnrollmentStatus.ACTIVE)
                .count();

        int attTotal = 0;
        int present = 0;
        double scoreSum = 0.0;
        int scoreCount = 0;
        List<String> observations = new ArrayList<>();

        for (Enrollment e : enrollments) {
            for (Attendance a : attendanceRepository.findByEnrollmentId(e.getId())) {
                attTotal++;
                if (a.getStatus() == AttendanceStatus.PRESENT) {
                    present++;
                }
            }
            for (Evaluation ev : evaluationRepository.findByEnrollmentId(e.getId())) {
                scoreSum += ev.getScore();
                scoreCount++;
            }
            for (AcademicObservation o : academicObservationRepository.findByEnrollmentId(e.getId())) {
                observations.add(o.getObservation());
            }
        }

        double attendanceRate = attTotal == 0 ? 0.0 : (present * 100.0 / attTotal);
        Double avgScore = scoreCount == 0 ? null : scoreSum / scoreCount;

        boolean hasData = attTotal > 0 || scoreCount > 0 || !observations.isEmpty();
        if (!hasData) {
            return new GroupSummary("INSUFFICIENT_DATA",
                    "No existen datos suficientes para generar el resumen del grupo " + section.getGroupCode() + ".",
                    section.getId(), section.getGroupCode(), section.getCourse().getName(),
                    section.getCourse().getLanguage(), section.getCourse().getLevel(),
                    total, active, attendanceRate, avgScore, observations);
        }

        return new GroupSummary("OK",
                "Resumen del desempeño del grupo " + section.getGroupCode() + ".",
                section.getId(), section.getGroupCode(), section.getCourse().getName(),
                section.getCourse().getLanguage(), section.getCourse().getLevel(),
                total, active, attendanceRate, avgScore, observations);
    }

    // --- Familiar: acciones sobre sus hijos vinculados ---

    public record MyChild(String name, String relationship) {}

    private Parent currentParent() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.PARENT) {
            throw new AccessDeniedException("Solo un familiar puede usar esta acción");
        }
        return parentRepository.findByUser_Id(principal.getUser().getId())
                .orElseThrow(() -> new AccessDeniedException("No se encontró tu perfil de familiar"));
    }

    @Tool(description = """
            Lista los estudiantes vinculados al familiar autenticado, con su parentesco.
            Úsala cuando el familiar pregunte qué hijos o representados tiene vinculados.
            """)
    public List<MyChild> getMyChildren() {
        Parent parent = currentParent();
        return studentParentRepository.findByParentId(parent.getId()).stream()
                .map(l -> new MyChild(l.getStudent().getUser().getFullName(), l.getRelationship()))
                .toList();
    }

    @Tool(description = """
            Devuelve el avance académico de un hijo o representado vinculado al familiar autenticado:
            asistencias, inasistencias, promedio y resultado de nivel por curso.
            Úsala cuando el familiar pregunte por el avance de un hijo específico.
            """)
    public List<ParentReportItem> getChildProgress(
            @ToolParam(description = "Nombre del hijo o representado") String childName) {
        Parent parent = currentParent();
        String needle = normalizeName(childName);
        if (needle.isBlank()) {
            throw new BusinessRuleException("Indica el nombre del hijo");
        }
        List<StudentParent> links = studentParentRepository.findByParentId(parent.getId()).stream()
                .filter(l -> normalizeName(l.getStudent().getUser().getFullName()).contains(needle))
                .toList();
        if (links.isEmpty()) {
            throw new AccessDeniedException("No encontré un estudiante vinculado a tu cuenta llamado " + childName);
        }
        if (links.size() > 1) {
            throw new BusinessRuleException("Varios vinculados coinciden con " + childName + ". Pide el nombre completo.");
        }
        Student student = links.get(0).getStudent();
        String name = student.getUser().getFullName();
        return enrollmentRepository.findByStudentId(student.getId()).stream()
                .map(e -> buildProgressItem(name, e))
                .toList();
    }

    public record ChildAttendance(String groupCode, String date, String status, String observation) {}

    public record ChildEvaluation(String groupCode, String date, String type, Integer score, String feedback) {}

    public record ChildObservation(String groupCode, String date, String observation) {}

    public record ChildDetails(String student, List<MyEnrollment> enrollments, List<ChildAttendance> attendances,
                               List<ChildEvaluation> evaluations, List<ChildObservation> observations) {}

    private Student findChild(Parent parent, String childName) {
        String needle = normalizeName(childName);
        if (needle.isBlank()) {
            throw new BusinessRuleException("Indica el nombre del hijo");
        }
        List<StudentParent> links = studentParentRepository.findByParentId(parent.getId()).stream()
                .filter(l -> normalizeName(l.getStudent().getUser().getFullName()).contains(needle))
                .toList();
        if (links.isEmpty()) {
            throw new AccessDeniedException("No encontré un estudiante vinculado a tu cuenta llamado " + childName);
        }
        if (links.size() > 1) {
            throw new BusinessRuleException("Varios vinculados coinciden con " + childName + ". Pide el nombre completo.");
        }
        return links.get(0).getStudent();
    }

    @Tool(description = """
            Devuelve el detalle de un hijo o representado vinculado al familiar autenticado: sus matrículas con horario,
            cada asistencia con fecha, cada nota con fecha y tipo, y cada observación académica con fecha.
            Úsala cuando el familiar pida el detalle, las notas, las asistencias u observaciones de su hijo.
            """)
    public ChildDetails getChildDetails(@ToolParam(description = "Nombre del hijo o representado") String childName) {
        Parent parent = currentParent();
        Student student = findChild(parent, childName);
        List<Enrollment> enrollments = enrollmentRepository.findByStudentId(student.getId());

        List<MyEnrollment> myEnrollments = enrollments.stream()
                .map(e -> new MyEnrollment(
                        e.getSection().getGroupCode(),
                        e.getSection().getCourse().getName(),
                        e.getSection().getCourse().getLevel(),
                        e.getSection().getDayOfWeek() + " " + e.getSection().getStartTime() + "-" + e.getSection().getEndTime(),
                        e.getStatus().name(),
                        String.valueOf(e.getEnrollmentDate())))
                .toList();

        List<ChildAttendance> attendances = enrollments.stream()
                .flatMap(e -> attendanceRepository.findByEnrollmentId(e.getId()).stream()
                        .map(a -> new ChildAttendance(e.getSection().getGroupCode(), String.valueOf(a.getDate()),
                                a.getStatus().name(), a.getObservation())))
                .toList();

        List<ChildEvaluation> evaluations = enrollments.stream()
                .flatMap(e -> evaluationRepository.findByEnrollmentId(e.getId()).stream()
                        .map(ev -> new ChildEvaluation(e.getSection().getGroupCode(), String.valueOf(ev.getDate()),
                                String.valueOf(ev.getType()), ev.getScore(), ev.getFeedback())))
                .toList();

        List<ChildObservation> observations = enrollments.stream()
                .flatMap(e -> academicObservationRepository.findByEnrollmentId(e.getId()).stream()
                        .map(o -> new ChildObservation(e.getSection().getGroupCode(), String.valueOf(o.getDate()),
                                o.getObservation())))
                .toList();

        return new ChildDetails(student.getUser().getFullName(), myEnrollments, attendances, evaluations, observations);
    }

    // --- Coordinador: gestión del centro ---

    public record CourseInfo(String name, String language, String level) {}

    public record SectionInfo(String groupCode, String course, String level, String schedule, String teacher,
                              int availableVacancies, int totalVacancies) {}

    public record GroupEnrollment(String student, String status, String enrollmentDate) {}

    public record TeacherInfo(String name, String specialty, boolean active) {}

    public record FamilyLink(String student, String parent, String relationship) {}

    private Coordinator currentCoordinator() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.COORDINATOR) {
            throw new AccessDeniedException("Solo un coordinador puede usar esta acción");
        }
        return coordinatorRepository.findByUser_Id(principal.getUser().getId())
                .orElseThrow(() -> new AccessDeniedException("No se encontró tu perfil de coordinador"));
    }

    private Section sectionByCode(String groupCode) {
        String code = groupCode == null ? "" : groupCode.trim();
        return sectionRepository.findAll().stream()
                .filter(s -> normalizeCode(s.getGroupCode()).equals(normalizeCode(code)))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("No encontré el grupo " + code));
    }

    private <T> T uniqueMatch(List<T> items, Function<T, String> name, String needle, String what) {
        String n = normalizeName(needle);
        if (n.isBlank()) {
            throw new BusinessRuleException("Indica el nombre " + what);
        }
        List<T> matches = items.stream().filter(i -> normalizeName(name.apply(i)).contains(n)).toList();
        if (matches.isEmpty()) {
            throw new ResourceNotFoundException("No encontré " + what + " llamado " + needle);
        }
        if (matches.size() > 1) {
            throw new BusinessRuleException("Varios coinciden con " + needle + ": "
                    + matches.stream().map(name).toList() + ". Pide el nombre completo.");
        }
        return matches.get(0);
    }

    @Tool(description = "Lista los cursos del centro con idioma y nivel. Úsala cuando el coordinador pregunte qué cursos hay.")
    public List<CourseInfo> getCourses() {
        currentCoordinator();
        return courseRepository.findAll().stream()
                .map(c -> new CourseInfo(c.getName(), c.getLanguage(), c.getLevel()))
                .toList();
    }

    @Tool(description = """
            Lista todas las secciones (grupos) con horario, docente y vacantes disponibles.
            Úsala cuando el coordinador pregunte por grupos, horarios, docentes o vacantes.
            """)
    public List<SectionInfo> getAllSections() {
        currentCoordinator();
        return sectionRepository.findAll().stream()
                .map(s -> new SectionInfo(
                        s.getGroupCode(),
                        s.getCourse().getName(),
                        s.getCourse().getLevel(),
                        s.getDayOfWeek() + " " + s.getStartTime() + "-" + s.getEndTime(),
                        s.getTeacher() == null ? null : s.getTeacher().getUser().getFullName(),
                        s.getAvailableVacancies(),
                        s.getTotalVacancies()))
                .toList();
    }

    @Tool(description = "Lista los alumnos de un grupo con su estado de matrícula. Úsala cuando pregunte quién está en un grupo.")
    public List<GroupEnrollment> getGroupEnrollments(
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode) {
        currentCoordinator();
        Section section = sectionByCode(groupCode);
        return enrollmentRepository.findBySectionId(section.getId()).stream()
                .map(e -> new GroupEnrollment(
                        e.getStudent().getUser().getFullName(),
                        e.getStatus().name(),
                        String.valueOf(e.getEnrollmentDate())))
                .toList();
    }

    @Tool(description = "Lista los docentes del centro con su especialidad y si están activos.")
    public List<TeacherInfo> getTeachers() {
        currentCoordinator();
        return teacherRepository.findAll().stream()
                .map(t -> new TeacherInfo(t.getUser().getFullName(), t.getSpecialty(), Boolean.TRUE.equals(t.getActive())))
                .toList();
    }

    @Tool(description = "Lista los vínculos entre alumnos y familiares, con el parentesco de cada uno.")
    public List<FamilyLink> getFamilyLinks() {
        currentCoordinator();
        return studentParentRepository.findAll().stream()
                .map(l -> new FamilyLink(
                        l.getStudent().getUser().getFullName(),
                        l.getParent().getUser().getFullName(),
                        l.getRelationship()))
                .toList();
    }

    @Tool(description = """
            Da de baja la matrícula de un alumno en un grupo.
            Con confirmRequested = false pide confirmación. Con true la aplica.
            """)
    public String dropEnrollment(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode,
            @ToolParam(description = "false para pedir confirmación, true si el coordinador ya confirmó") boolean confirmRequested) {
        currentCoordinator();
        Section section = sectionByCode(groupCode);
        Enrollment e = findStudentEnrollment(section, studentName);
        String student = e.getStudent().getUser().getFullName();
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Dar de baja a " + student + " del grupo " + section.getGroupCode()
                    + ". Pide confirmación al coordinador.";
        }
        enrollmentService.drop(e.getId());
        return "REGISTERED: Baja aplicada a " + student + " en " + section.getGroupCode() + ".";
    }

    @Tool(description = """
            Transfiere a un alumno de un grupo a otro del mismo curso.
            Con confirmRequested = false pide confirmación. Con true lo aplica.
            """)
    public String transferEnrollment(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo de origen") String fromGroupCode,
            @ToolParam(description = "Código del grupo de destino") String toGroupCode,
            @ToolParam(description = "false para pedir confirmación, true si el coordinador ya confirmó") boolean confirmRequested) {
        currentCoordinator();
        Section from = sectionByCode(fromGroupCode);
        Section to = sectionByCode(toGroupCode);
        Enrollment e = findStudentEnrollment(from, studentName);
        String student = e.getStudent().getUser().getFullName();
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Transferir a " + student + " de " + from.getGroupCode()
                    + " a " + to.getGroupCode() + ". Pide confirmación al coordinador.";
        }
        enrollmentService.transfer(e.getId(), to.getId());
        return "REGISTERED: " + student + " transferido de " + from.getGroupCode() + " a " + to.getGroupCode() + ".";
    }

    @Tool(description = """
            Vincula a un familiar con un alumno, con el parentesco indicado.
            Con confirmRequested = false pide confirmación. Con true lo guarda.
            """)
    public String linkFamily(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Nombre del familiar") String parentName,
            @ToolParam(description = "Parentesco, ej. Madre, Padre, Tutor") String relationship,
            @ToolParam(description = "false para pedir confirmación, true si el coordinador ya confirmó") boolean confirmRequested) {
        currentCoordinator();
        Student student = uniqueMatch(studentRepository.findAll(), s -> s.getUser().getFullName(), studentName, "el alumno");
        Parent parent = uniqueMatch(parentRepository.findAll(), p -> p.getUser().getFullName(), parentName, "el familiar");
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Vincular a " + parent.getUser().getFullName() + " como " + relationship
                    + " de " + student.getUser().getFullName() + ". Pide confirmación al coordinador.";
        }
        studentParentService.create(new StudentParentRequestDTO(student.getId(), parent.getId(), relationship, false));
        return "REGISTERED: Vínculo guardado entre " + parent.getUser().getFullName() + " y "
                + student.getUser().getFullName() + ".";
    }

    @Tool(description = """
            Quita el vínculo entre un familiar y un alumno.
            Con confirmRequested = false pide confirmación. Con true lo elimina.
            """)
    public String unlinkFamily(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Nombre del familiar") String parentName,
            @ToolParam(description = "false para pedir confirmación, true si el coordinador ya confirmó") boolean confirmRequested) {
        currentCoordinator();
        Student student = uniqueMatch(studentRepository.findAll(), s -> s.getUser().getFullName(), studentName, "el alumno");
        Parent parent = uniqueMatch(parentRepository.findAll(), p -> p.getUser().getFullName(), parentName, "el familiar");
        StudentParent link = studentParentRepository.findByParentId(parent.getId()).stream()
                .filter(l -> l.getStudent().getId().equals(student.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("No hay vínculo entre esos dos"));
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Quitar el vínculo entre " + parent.getUser().getFullName() + " y "
                    + student.getUser().getFullName() + ". Pide confirmación al coordinador.";
        }
        studentParentService.delete(link.getId());
        return "REGISTERED: Vínculo eliminado.";
    }

    @Tool(description = """
            Crea un grupo nuevo (sección) de un curso, con horario, aula, vacantes y docente opcional.
            Con confirmRequested = false muestra el resumen y pide confirmación. Con true lo crea.
            """)
    public String createSection(
            @ToolParam(description = "Código del grupo nuevo, ej. ING-A1-C") String groupCode,
            @ToolParam(description = "Días en inglés separados por coma, ej. MONDAY,WEDNESDAY") String dayOfWeek,
            @ToolParam(description = "Hora de inicio HH:mm, ej. 08:00") String startTime,
            @ToolParam(description = "Hora de fin HH:mm, ej. 10:00") String endTime,
            @ToolParam(description = "Aula, ej. Aula 101", required = false) String classroom,
            @ToolParam(description = "Número total de vacantes") Integer totalVacancies,
            @ToolParam(description = "Nombre del curso, ej. Inglés A1") String courseName,
            @ToolParam(description = "Nivel del curso, ej. A1. Opcional si el nombre es único", required = false) String courseLevel,
            @ToolParam(description = "Nombre del docente. Vacío si no tiene", required = false) String teacherName,
            @ToolParam(description = "false para pedir confirmación, true si el coordinador ya confirmó") boolean confirmRequested) {
        currentCoordinator();
        if (totalVacancies == null || totalVacancies < 1) {
            return "NOT_VALID: Las vacantes deben ser al menos 1.";
        }
        String cName = courseName == null ? "" : courseName.trim();
        List<Course> courses = courseRepository.findAll().stream()
                .filter(c -> c.getName().equalsIgnoreCase(cName))
                .filter(c -> courseLevel == null || courseLevel.isBlank() || c.getLevel().equalsIgnoreCase(courseLevel.trim()))
                .toList();
        if (courses.size() != 1) {
            throw new BusinessRuleException(courses.isEmpty()
                    ? "No encontré el curso " + courseName + (courseLevel == null || courseLevel.isBlank() ? "" : " " + courseLevel)
                    : "Hay varios cursos llamados " + courseName + ". Indica el nivel.");
        }
        Course course = courses.get(0);
        Teacher teacher = (teacherName == null || teacherName.isBlank()) ? null
                : uniqueMatch(teacherRepository.findAll(), t -> t.getUser().getFullName(), teacherName, "el docente");
        String teacherText = teacher == null ? "sin docente" : teacher.getUser().getFullName();
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Crear grupo " + groupCode + " de " + course.getName() + " (" + course.getLevel()
                    + "), " + dayOfWeek + " " + startTime + "-" + endTime + ", " + totalVacancies + " vacantes, "
                    + teacherText + ". Pide confirmación al coordinador.";
        }
        sectionService.create(new SectionRequestDTO(groupCode, dayOfWeek, startTime, endTime, classroom,
                totalVacancies, totalVacancies, course.getId(), teacher == null ? null : teacher.getId()));
        return "REGISTERED: Grupo " + groupCode + " creado.";
    }

    // --- Docente: acciones sobre sus propios grupos ---

    public record TeacherGroup(String groupCode, String course, String level, String schedule,
                               int availableVacancies, int totalVacancies, List<String> students) {}

    public record StudentRecords(String student, String groupCode, int attendancePresent, int attendanceTotal,
                                 Double averageScore, List<String> observations, String levelResult) {}

    private Teacher currentTeacher() {
        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.TEACHER) {
            throw new AccessDeniedException("Solo un docente puede usar esta acción");
        }
        return teacherRepository.findByUser_Id(principal.getUser().getId())
                .orElseThrow(() -> new AccessDeniedException("No se encontró tu perfil de docente"));
    }

    private Section ownedSection(Teacher teacher, String groupCode) {
        String code = groupCode == null ? "" : groupCode.trim();
        return sectionRepository.findByTeacherId(teacher.getId()).stream()
                .filter(s -> normalizeCode(s.getGroupCode()).equals(normalizeCode(code)))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException("El grupo " + code + " no existe o no es tuyo"));
    }

    private Enrollment findStudentEnrollment(Section section, String studentName) {
        String needle = normalizeName(studentName);
        if (needle.isBlank()) {
            throw new BusinessRuleException("Indica el nombre del alumno");
        }
        List<Enrollment> matches = enrollmentRepository.findBySectionId(section.getId()).stream()
                .filter(e -> e.getStatus() == EnrollmentStatus.ACTIVE)
                .filter(e -> normalizeName(e.getStudent().getUser().getFullName()).contains(needle))
                .toList();
        if (matches.isEmpty()) {
            throw new ResourceNotFoundException("No encontré un alumno activo llamado " + studentName
                    + " en el grupo " + section.getGroupCode());
        }
        if (matches.size() > 1) {
            String names = matches.stream().map(e -> e.getStudent().getUser().getFullName()).toList().toString();
            throw new BusinessRuleException("Varios alumnos coinciden con " + studentName + ": " + names
                    + ". Pide el nombre completo.");
        }
        return matches.get(0);
    }

    private LocalDate parseDate(String date) {
        return (date == null || date.isBlank()) ? LocalDate.now() : LocalDate.parse(date.trim());
    }

    @Tool(description = """
            Lista los grupos que dicta el docente autenticado, con horario, vacantes disponibles y total, y los alumnos activos de cada uno.
            Úsala cuando el docente pregunte por sus grupos, alumnos, horarios o vacantes, o para conocer los nombres exactos antes de registrar algo.
            """)
    public List<TeacherGroup> getMyGroups() {
        Teacher teacher = currentTeacher();
        return sectionRepository.findByTeacherId(teacher.getId()).stream()
                .map(s -> new TeacherGroup(
                        s.getGroupCode(),
                        s.getCourse().getName(),
                        s.getCourse().getLevel(),
                        s.getDayOfWeek() + " " + s.getStartTime() + "-" + s.getEndTime(),
                        s.getAvailableVacancies(),
                        s.getTotalVacancies(),
                        enrollmentRepository.findBySectionId(s.getId()).stream()
                                .filter(e -> e.getStatus() == EnrollmentStatus.ACTIVE)
                                .map(e -> e.getStudent().getUser().getFullName())
                                .toList()))
                .toList();
    }

    @Tool(description = """
            Devuelve el registro de un alumno dentro de un grupo del docente: asistencias (presentes/total),
            promedio de notas, observaciones y resultado de nivel si existe.
            Úsala cuando el docente pregunte por el avance, asistencia o notas de un alumno de su grupo.
            """)
    public StudentRecords getStudentRecords(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode) {
        Teacher teacher = currentTeacher();
        Section section = ownedSection(teacher, groupCode);
        Enrollment e = findStudentEnrollment(section, studentName);

        List<Attendance> att = attendanceRepository.findByEnrollmentId(e.getId());
        int present = (int) att.stream().filter(a -> a.getStatus() == AttendanceStatus.PRESENT).count();

        List<Evaluation> evals = evaluationRepository.findByEnrollmentId(e.getId());
        Double avg = evals.isEmpty() ? null : evals.stream().mapToInt(Evaluation::getScore).average().orElse(0.0);

        List<String> obs = academicObservationRepository.findByEnrollmentId(e.getId()).stream()
                .map(AcademicObservation::getObservation)
                .toList();

        List<LevelEvaluation> levels = levelEvaluationRepository.findByEnrollmentId(e.getId());
        String levelResult = levels.isEmpty() ? null
                : levels.stream().anyMatch(le -> le.getResult() == LevelEvaluationResult.APPROVED)
                        ? "APPROVED"
                        : levels.get(levels.size() - 1).getResult().name();

        return new StudentRecords(e.getStudent().getUser().getFullName(), section.getGroupCode(),
                present, att.size(), avg, obs, levelResult);
    }

    @Tool(description = """
            Registra la asistencia de un alumno de un grupo del docente.
            Con confirmRequested = false muestra el resumen y pide confirmación (devuelve CONFIRMATION_REQUIRED).
            Con confirmRequested = true la guarda. Solo úsala cuando el docente pida registrar asistencia.
            """)
    public String registerAttendance(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode,
            @ToolParam(description = "Estado: PRESENT, ABSENT, LATE o JUSTIFIED") AttendanceStatus status,
            @ToolParam(description = "Fecha yyyy-MM-dd. Vacío = hoy", required = false) String date,
            @ToolParam(description = "Observación opcional", required = false) String observation,
            @ToolParam(description = "false para pedir confirmación, true si el docente ya confirmó") boolean confirmRequested) {
        Teacher teacher = currentTeacher();
        Section section = ownedSection(teacher, groupCode);
        Enrollment e = findStudentEnrollment(section, studentName);
        LocalDate day = parseDate(date);
        String student = e.getStudent().getUser().getFullName();

        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Registrar asistencia " + status + " para " + student
                    + " en " + section.getGroupCode() + " el " + day + ". Pide confirmación al docente.";
        }
        attendanceService.create(new AttendanceRequestDTO(e.getId(), day, status, observation));
        return "REGISTERED: Asistencia " + status + " guardada para " + student + " el " + day + ".";
    }

    @Tool(description = """
            Registra una nota de evaluación (PARTIAL o FINAL, puntaje 0 a 100) de un alumno de un grupo del docente.
            Con confirmRequested = false muestra el resumen y pide confirmación. Con true la guarda.
            """)
    public String registerEvaluation(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode,
            @ToolParam(description = "Tipo: PARTIAL o FINAL") EvaluationType type,
            @ToolParam(description = "Puntaje de 0 a 100") Integer score,
            @ToolParam(description = "Fecha yyyy-MM-dd. Vacío = hoy", required = false) String date,
            @ToolParam(description = "Retroalimentación opcional", required = false) String feedback,
            @ToolParam(description = "false para pedir confirmación, true si el docente ya confirmó") boolean confirmRequested) {
        Teacher teacher = currentTeacher();
        Section section = ownedSection(teacher, groupCode);
        Enrollment e = findStudentEnrollment(section, studentName);
        LocalDate day = parseDate(date);
        String student = e.getStudent().getUser().getFullName();

        if (score == null || score < 0 || score > 100) {
            return "NOT_VALID: El puntaje debe estar entre 0 y 100.";
        }
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Registrar nota " + type + " de " + score + " para " + student
                    + " en " + section.getGroupCode() + " el " + day + ". Pide confirmación al docente.";
        }
        evaluationService.create(new EvaluationRequestDTO(e.getId(), type, day, score, feedback));
        return "REGISTERED: Nota " + type + " de " + score + " guardada para " + student + ".";
    }

    @Tool(description = """
            Registra una observación académica sobre un alumno de un grupo del docente.
            Con confirmRequested = false muestra el resumen y pide confirmación. Con true la guarda.
            """)
    public String registerObservation(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode,
            @ToolParam(description = "Texto de la observación") String observation,
            @ToolParam(description = "Fecha yyyy-MM-dd. Vacío = hoy", required = false) String date,
            @ToolParam(description = "false para pedir confirmación, true si el docente ya confirmó") boolean confirmRequested) {
        Teacher teacher = currentTeacher();
        Section section = ownedSection(teacher, groupCode);
        Enrollment e = findStudentEnrollment(section, studentName);
        LocalDate day = parseDate(date);
        String student = e.getStudent().getUser().getFullName();

        if (observation == null || observation.isBlank()) {
            return "NOT_VALID: Falta el texto de la observación.";
        }
        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Registrar observación para " + student + " en "
                    + section.getGroupCode() + " el " + day + ": \"" + observation + "\". Pide confirmación al docente.";
        }
        academicObservationService.create(new AcademicObservationRequestDTO(e.getId(), day, observation));
        return "REGISTERED: Observación guardada para " + student + ".";
    }

    @Tool(description = """
            Registra el resultado de evaluación de nivel (APPROVED o FAILED) de un alumno de un grupo del docente.
            IMPORTANTE: esto cambia el estado de la matrícula y notifica al alumno y a sus familiares.
            Con confirmRequested = false muestra el resumen y pide confirmación. Con true lo registra.
            """)
    public String registerLevelResult(
            @ToolParam(description = "Nombre del alumno") String studentName,
            @ToolParam(description = "Código del grupo, ej. ING-A1-A") String groupCode,
            @ToolParam(description = "Resultado: APPROVED o FAILED") LevelEvaluationResult result,
            @ToolParam(description = "Comentarios opcionales", required = false) String comments,
            @ToolParam(description = "Fecha yyyy-MM-dd. Vacío = hoy", required = false) String date,
            @ToolParam(description = "false para pedir confirmación, true si el docente ya confirmó") boolean confirmRequested) {
        Teacher teacher = currentTeacher();
        Section section = ownedSection(teacher, groupCode);
        Enrollment e = findStudentEnrollment(section, studentName);
        LocalDate day = parseDate(date);
        String student = e.getStudent().getUser().getFullName();

        if (!confirmRequested) {
            return "CONFIRMATION_REQUIRED: Registrar resultado de nivel " + result + " para " + student
                    + " en " + section.getGroupCode() + ". Esto cambia la matrícula y notifica al alumno y a sus familiares. Pide confirmación explícita al docente.";
        }
        levelEvaluationService.create(new LevelEvaluationRequestDTO(e.getId(), day, result, comments));
        return "REGISTERED: Resultado de nivel " + result + " guardado para " + student + ".";
    }

    // US29: Matricula al estudiante autenticado en la sección indicada.
    @Tool(description = """
        Matricula al estudiante autenticado en la sección indicada.
        Con confirmRequested = false muestra el resumen de la sección y pide confirmación
        (devuelve CONFIRMATION_REQUIRED). Con confirmRequested = true registra la matrícula.
        Úsala cuando el estudiante pida matricularse en un curso específico.
        """)
    public String enrollStudent(
            @ToolParam(description = "ID de la sección en la que el estudiante quiere matricularse")
            Long sectionId,
            @ToolParam(description = "true si el usuario ya confirmó la matrícula, false para pedir confirmación")
            boolean confirmRequested) {

        UserPrincipal principal = CurrentUser.getPrincipal();
        if (principal == null || principal.getUser().getRole() != Role.STUDENT) {
            throw new AccessDeniedException("Solo un estudiante puede matricularse");
        }

        Section section = sectionRepository.findById(sectionId).orElse(null);
        if (section == null) {
            return "{\"status\": \"NOT_FOUND\", \"message\": \"No se encontró la sección indicada.\"}";
        }

        if (section.getAvailableVacancies() <= 0) {
            return "{\"status\": \"NO_VACANCIES\", \"message\": \"La sección no tiene vacantes disponibles.\"}";
        }

        if (!confirmRequested) {
            return String.format(
                    "{\"status\": \"CONFIRMATION_REQUIRED\", \"sectionId\": %d, \"groupCode\": \"%s\", \"course\": \"%s\", \"level\": \"%s\", \"schedule\": \"%s %s-%s\", \"vacancies\": %d}",
                    section.getId(),
                    section.getGroupCode(),
                    section.getCourse().getName(),
                    section.getCourse().getLevel(),
                    section.getDayOfWeek(),
                    section.getStartTime(),
                    section.getEndTime(),
                    section.getAvailableVacancies()
            );
        }

        try {
            EnrollmentRequestDTO dto = new EnrollmentRequestDTO(null, sectionId, java.time.LocalDate.now(), EnrollmentStatus.ACTIVE);
            enrollmentService.create(dto);
            return String.format(
                    "{\"status\": \"ENROLLED\", \"message\": \"Te matriculaste correctamente en %s (%s).\", \"groupCode\": \"%s\"}",
                    section.getCourse().getName(),
                    section.getCourse().getLevel(),
                    section.getGroupCode()
            );
        } catch (com.comzhichi.exception.BusinessRuleException ex) {
            return String.format(
                    "{\"status\": \"REJECTED\", \"message\": \"%s\"}",
                    ex.getMessage()
            );
        }
    }
}